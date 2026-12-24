package security

import (
	"errors"
	"net/http/httptest"
	"os"
	"testing"
)

type failingEntropyReader struct{}

func (failingEntropyReader) Read([]byte) (int, error) {
	return 0, errors.New("entropy source unavailable")
}

func TestGenerateTokenFailsClosedWithoutEntropy(t *testing.T) {
	old := secureRandom
	secureRandom = failingEntropyReader{}
	defer func() { secureRandom = old }()

	token, err := GenerateToken()
	if err == nil || token != "" {
		t.Fatalf("GenerateToken() = %q, %v; want empty token and an error", token, err)
	}
}

func TestResolveTokenFailsWithoutEntropy(t *testing.T) {
	oldRandom := secureRandom
	secureRandom = failingEntropyReader{}
	defer func() { secureRandom = oldRandom }()

	home := t.TempDir()
	t.Setenv("HOME", home)
	if token := ResolveToken(""); token != "" {
		t.Fatalf("ResolveToken() = %q; want empty on entropy failure", token)
	}
	if _, err := os.Stat(getTokenFilePath()); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("a failed generation must not leave a token file behind: %v", err)
	}
}

func TestTrustProxyHeadersDefaultsOff(t *testing.T) {
	if TrustProxyHeaders {
		t.Fatal("TrustProxyHeaders must default to off")
	}
	old := TrustProxyHeaders
	defer func() { TrustProxyHeaders = old }()

	req := httptest.NewRequest("GET", "/api/anything", nil)
	req.RemoteAddr = "127.0.0.1:43210"
	req.Header.Set("X-Forwarded-For", "203.0.113.9")
	if got := clientIP(req); got != "127.0.0.1" {
		t.Fatalf("untrusted header changed client IP to %q", got)
	}
	TrustProxyHeaders = true
	if got := clientIP(req); got != "203.0.113.9" {
		t.Fatalf("enabled proxy header was not honoured: %q", got)
	}
}
