package api

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestUserBehaviourCacheAndPreflight(t *testing.T) {
	calls := 0
	h := &UserBehaviour{origin: "https://example.test", build: func(context.Context) ([]byte, error) {
		calls++
		return []byte(`{"daily":[]}`), nil
	}}
	preflight := httptest.NewRecorder()
	h.ServeHTTP(preflight, httptest.NewRequest(http.MethodOptions, "/", nil))
	if preflight.Code != http.StatusNoContent || calls != 0 {
		t.Fatalf("preflight status=%d calls=%d", preflight.Code, calls)
	}
	for i := 0; i < 2; i++ {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/", nil))
		if w.Code != http.StatusOK || w.Body.String() != `{"daily":[]}` || w.Header().Get("Access-Control-Allow-Origin") != h.origin {
			t.Fatalf("response status=%d body=%s", w.Code, w.Body.String())
		}
	}
	if calls != 1 {
		t.Fatalf("expected one build, got %d", calls)
	}
	h.at = time.Now().Add(-userBehaviourTTL)
	h.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, "/", nil))
	if calls != 2 {
		t.Fatalf("expected cache refresh, got %d builds", calls)
	}
}

func TestUserBehaviourBuildFailureIsNotCached(t *testing.T) {
	calls := 0
	h := &UserBehaviour{origin: "*", build: func(context.Context) ([]byte, error) {
		calls++
		return nil, errors.New("database unavailable")
	}}
	for i := 0; i < 2; i++ {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/", nil))
		if w.Code != http.StatusServiceUnavailable {
			t.Fatalf("status=%d", w.Code)
		}
	}
	if calls != 2 {
		t.Fatalf("expected retry after error, got %d builds", calls)
	}
}
