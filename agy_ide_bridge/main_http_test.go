package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"

	"gemini-server/pkg/security"
)

type countReadsBody struct {
	reads int
	err   error
}

func (b *countReadsBody) Read([]byte) (int, error) {
	b.reads++
	if b.err != nil {
		return 0, b.err
	}
	return 0, io.EOF
}

func TestBridgeHTTPAuthHappensBeforeReadingBody(t *testing.T) {
	token := "abcdef123456"
	called := false
	mux := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		called = true
		w.WriteHeader(http.StatusOK)
	})
	h := newBridgeHTTPHandler(token, mux)

	body := &countReadsBody{err: errors.New("unauthenticated body must not be read")}
	req := httptest.NewRequest(http.MethodPost, "/api/anything", body)
	req.Header.Set("Content-Type", "application/json")
	req.ContentLength = 1024
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("got %d, want 401: %s", rec.Code, rec.Body)
	}
	if body.reads != 0 {
		t.Fatalf("unauthenticated request read the body %d times", body.reads)
	}
	if called {
		t.Fatal("handler ran for an unauthenticated request")
	}

	// CORS preflight is answered without auth and without reading the body.
	body = &countReadsBody{err: errors.New("preflight body must not be read")}
	req = httptest.NewRequest(http.MethodOptions, "/api/anything", body)
	req.Header.Set("Origin", "https://example.test")
	req.Header.Set("Access-Control-Request-Method", "POST")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || body.reads != 0 || called {
		t.Fatalf("preflight: code=%d reads=%d called=%v", rec.Code, body.reads, called)
	}
}

func TestBridgeHTTPAllowsAuthenticatedBodyAndCapsIt(t *testing.T) {
	token := "abcdef123456"
	var got []byte
	mux := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var err error
		got, err = io.ReadAll(r.Body)
		if err != nil {
			var maxErr *http.MaxBytesError
			if errors.As(err, &maxErr) {
				w.WriteHeader(http.StatusRequestEntityTooLarge)
				return
			}
			w.WriteHeader(http.StatusInternalServerError)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]interface{}{"ok": true})
	})
	h := newBridgeHTTPHandler(token, mux)

	payload := []byte(`{"hello":"world"}`)
	req := httptest.NewRequest(http.MethodPost, "/api/echo", bytes.NewReader(payload))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set(security.BuildFramedHeader(token), "1")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || !bytes.Equal(got, payload) {
		t.Fatalf("authenticated request: code=%d body=%q response=%s", rec.Code, got, rec.Body)
	}

	old := maxJSONBodyBytes
	maxJSONBodyBytes = 8
	defer func() { maxJSONBodyBytes = old }()
	req = httptest.NewRequest(http.MethodPost, "/api/echo", bytes.NewReader(bytes.Repeat([]byte("x"), 100)))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set(security.BuildFramedHeader(token), "1")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("oversized request: code=%d want 413: %s", rec.Code, rec.Body)
	}
}
