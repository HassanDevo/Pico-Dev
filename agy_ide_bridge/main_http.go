package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"runtime/debug"
	"regexp"
	"strings"

	"gemini-server/pkg/security"
)

// Request body ceilings. Uploads are streamed to disk; JSON bodies keep the old 256 MB ceiling. Variables so tests
// can lower them without allocating huge bodies.
var (
	maxJSONBodyBytes      int64 = 256 << 20
	maxMultipartBodyBytes int64 = (2 << 30) + (1 << 20)
	maxUploadBodyBytes    int64 = 4 << 30
)

func isStreamingBody(r *http.Request) bool {
	if r.URL.Path == "/api/fs/upload" || r.URL.Path == "/api/conversations/restore" || r.URL.Path == "/api/conversations/import" {
		return true
	}
	ct := strings.ToLower(strings.TrimSpace(r.Header.Get("Content-Type")))
	for _, p := range []string{"multipart/form-data", "application/octet-stream", "application/zip", "application/x-zip", "video/", "audio/", "image/"} {
		if strings.HasPrefix(ct, p) {
			return true
		}
	}
	return false
}

func requestBodyLimit(r *http.Request) int64 {
	if r.URL.Path == "/api/fs/upload" {
		return maxUploadBodyBytes
	}
	ct := strings.ToLower(strings.TrimSpace(r.Header.Get("Content-Type")))
	if strings.HasPrefix(ct, "multipart/form-data") {
		return maxMultipartBodyBytes
	}
	if isStreamingBody(r) {
		return maxUploadBodyBytes
	}
	return maxJSONBodyBytes
}

// newBridgeHTTPHandler builds the middleware stack in the order security needs:
// CORS (OPTIONS never reaches a handler) -> auth -> body cap/logging/panic recovery -> API mux.
// Authentication runs before recovery reads even a byte of the request body, so an unauthenticated caller can
// never make the bridge hold or parse a large payload.
func newBridgeHTTPHandler(secToken string, mux http.Handler) http.Handler {
	recovery := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.ToLower(r.Header.Get("Upgrade")) == "websocket" || r.URL.Path == "/ws" {
			defer func() {
				if p := recover(); p != nil {
					log.Printf("\033[1;31m[WS CRASH / PANIC RECOVERED] %s: %v\033[0m\n", r.URL.Path, p)
					debug.PrintStack()
				}
			}()
			mux.ServeHTTP(w, r)
			return
		}

		if r.Body != nil {
			if limit := requestBodyLimit(r); limit > 0 {
				r.Body = http.MaxBytesReader(w, r.Body, limit)
			}
		}

		var reqPayload string
		// JSON bodies: keep a short copy for error logs; uploads/archives stream untouched.
		if r.Body != nil && !isStreamingBody(r) && r.URL.Path != "/api/fs/storage" {
			bodyBytes, err := io.ReadAll(io.LimitReader(r.Body, 64<<10))
			if len(bodyBytes) > 0 {
				r.Body = struct {
					io.Reader
					io.Closer
				}{io.MultiReader(bytes.NewReader(bodyBytes), r.Body), r.Body}
			}
			if err == nil && len(bodyBytes) > 0 && r.URL.Path != "/api/fs/storage" {
				trimmed := strings.TrimSpace(string(bodyBytes))
				redacted := redactPayload(trimmed)
				if len(redacted) > 300 {
					reqPayload = redacted[:300] + "... (truncated)"
				} else {
					reqPayload = redacted
				}
			}
		}

		rec := &statusRecorder{
			ResponseWriter: w,
			statusCode:     http.StatusOK,
		}

		defer func() {
			if p := recover(); p != nil {
				rawStack := debug.Stack()
				reason, codeLoc := formatHumanCrash(p, rawStack)

				log.Printf("\033[1;31m═══════════════════════════════════════════════════════════════\033[0m\n")
				log.Printf("\033[1;31m[API CRASH RECOVERED SAFELY] %s %s\033[0m\n", r.Method, r.URL.Path)
				if r.URL.RawQuery != "" {
					log.Printf("  \033[1;33m• Query:\033[0m    %s\n", r.URL.RawQuery)
				}
				if reqPayload != "" {
					log.Printf("  \033[1;33m• Payload:\033[0m  %s\n", reqPayload)
				}
				log.Printf("  \033[1;31m• Reason:\033[0m   %s\n", reason)
				log.Printf("  \033[1;36m• Code Line:\033[0m %s\n", codeLoc)
				log.Printf("\033[1;31m═══════════════════════════════════════════════════════════════\033[0m\n")

				w.Header().Set("Content-Type", "application/json")
				w.WriteHeader(http.StatusInternalServerError)
				_ = json.NewEncoder(w).Encode(map[string]interface{}{
					"error":    fmt.Sprintf("Internal Server Error: %s", reason),
					"location": codeLoc,
					"success":  false,
				})
			}
		}()

		// Storage progress and results contain private paths and can be large.
		// Keep authentication, panic recovery and the response guard, without the log copy.
		if r.URL.Path == "/api/fs/storage" {
			mux.ServeHTTP(w, r)
			return
		}
		mux.ServeHTTP(rec, r)

		// Log API errors (status >= 400 or response payload containing "error" / "success":false)
		respStr := rec.responseBody.String()
		isErrorResp := rec.statusCode >= 400 || (strings.Contains(respStr, `"error"`) && strings.Contains(respStr, `"success":false`))
		if isErrorResp {
			log.Printf("\033[1;33m[API ERROR %d] %s %s\033[0m\n", rec.statusCode, r.Method, r.URL.Path)
			if r.URL.RawQuery != "" {
				log.Printf("  \033[33m• Query:\033[0m   %s\n", r.URL.RawQuery)
			}
			if reqPayload != "" {
				log.Printf("  \033[33m• Payload:\033[0m %s\n", reqPayload)
			}
			if len(respStr) > 0 {
				respSnippet := strings.TrimSpace(respStr)
				if len(respSnippet) > 300 {
					respSnippet = respSnippet[:300] + "... (truncated)"
				}
				log.Printf("  \033[31m• Error Response:\033[0m %s\n", respSnippet)
			}
		}
	})

	authed := security.AuthMiddleware(secToken, recovery)
	return security.GuardResponse(secToken, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PATCH, DELETE, OPTIONS")
		// Enumerate allowed headers explicitly; never use "*" (would allow arbitrary secret header names).
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Requested-With, Accept, Origin")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusOK)
			return
		}
		authed.ServeHTTP(w, r)
	}))
}


// redactPayload masks obvious secret fields in a logged request body.
func redactPayload(s string) string {
	re := regexp.MustCompile(`(?i)"(api_?key|password|token|secret|authorization)"\s*:\s*"[^"]*"`)
	return re.ReplaceAllString(s, `"$1":"***"`)
}
