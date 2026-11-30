package llm

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	openai "github.com/sashabaranov/go-openai"
)

// The chain exists for a flaky shared proxy, not for bad requests: walking it on a 400 would
// turn one rejected call into one per model and spend budget doing it.
func TestWorthFallback(t *testing.T) {
	cases := []struct {
		name string
		err  error
		want bool
	}{
		{"handshake dropped", io.ErrUnexpectedEOF, true},
		{"connection reset", &net.OpError{Op: "read", Err: errors.New("connection reset by peer")}, true},
		{"rate limited", &openai.APIError{HTTPStatusCode: 429}, true},
		{"upstream down", &openai.APIError{HTTPStatusCode: 503}, true},
		{"bad request", &openai.APIError{HTTPStatusCode: 400}, false},
		{"bad key", &openai.APIError{HTTPStatusCode: 401}, false},
		{"model not allowed", &openai.APIError{HTTPStatusCode: 403}, false},
		{"caller gave up", context.Canceled, false},
		{"caller timed out", context.DeadlineExceeded, false},
	}
	for _, c := range cases {
		if got := worthFallback(c.err); got != c.want {
			t.Errorf("%s: worthFallback = %v, want %v", c.name, got, c.want)
		}
	}
}

func TestChainSkipsPrimaryWhenEmpty(t *testing.T) {
	t.Setenv("LLM_MODEL", "primary-model")
	t.Setenv("LLM_FALLBACK_MODELS", " second , ,primary-model, third ")
	c := NewClient()
	want := []string{"primary-model", "second", "third"}
	if len(c.models) != len(want) {
		t.Fatalf("models = %v, want %v", c.models, want)
	}
	for i := range want {
		if c.models[i] != want[i] {
			t.Fatalf("models = %v, want %v", c.models, want)
		}
	}
	if c.Model() != "primary-model" {
		t.Errorf("Model() = %q, want the primary", c.Model())
	}
}

func TestChatAttemptTimeoutLeavesTimeForFallback(t *testing.T) {
	provider := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var req openai.ChatCompletionRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			t.Error(err)
			return
		}
		if req.Model == "slow" {
			<-r.Context().Done()
			return
		}
		w.Header().Set("Content-Type", "application/json")
		io.WriteString(w, `{"choices":[{"message":{"role":"assistant","content":"ok"}}]}`)
	}))
	defer provider.Close()
	t.Setenv("LLM_BASE_URL", provider.URL)
	t.Setenv("LLM_MODEL", "slow")
	t.Setenv("LLM_FALLBACK_MODELS", "fast")
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	var outcomes []error
	_, model, err := NewClient().completeObserved(ctx, openai.ChatCompletionRequest{}, 500*time.Millisecond, func(_ string, _ time.Time, _ openai.Usage, err error) {
		outcomes = append(outcomes, err)
	})
	if err != nil || model != "fast" || len(outcomes) != 2 || !errors.Is(outcomes[0], context.DeadlineExceeded) || outcomes[1] != nil {
		t.Fatalf("model=%q err=%v outcomes=%v", model, err, outcomes)
	}
}
