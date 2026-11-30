package llm

import (
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"strings"
	"time"

	openai "github.com/sashabaranov/go-openai"
)

var ErrChatResponse = errors.New("invalid structured chat response")

const chatAttemptTimeout = 10 * time.Second

//go:embed prompts/chat_system.md
var DefaultChatSystem string

//go:embed prompts/chat_scope.md
var chatScopePrompt string

type ChatAttempt func(model string, started time.Time, usage openai.Usage, err error)

type ChatDecision struct {
	Kind       string  `json:"kind"`
	Scope      string  `json:"scope"`
	Text       string  `json:"text"`
	Key        string  `json:"key"`
	Fact       string  `json:"fact"`
	ReplaceID  int64   `json:"replace_id"`
	OrderedIDs []int64 `json:"ordered_ids"`
}

// The same primary and fallback chain serves chat and forecasts. Each real provider attempt
// feeds the audit log.
func (c *Client) Chat(ctx context.Context, system string, input []byte, observe ChatAttempt) (ChatDecision, error) {
	req := openai.ChatCompletionRequest{
		Messages: []openai.ChatCompletionMessage{
			{Role: openai.ChatMessageRoleSystem, Content: strings.TrimSpace(system) + "\n\n" + strings.TrimSpace(chatScopePrompt)},
			{Role: openai.ChatMessageRoleUser, Content: string(input)},
		},
		MaxTokens: 850, Temperature: 0.3,
	}
	resp, _, err := c.completeObserved(ctx, req, chatAttemptTimeout, observe)
	if err != nil {
		return ChatDecision{}, err
	}
	if len(resp.Choices) == 0 {
		return ChatDecision{}, ErrChatResponse
	}
	raw := strings.TrimSpace(resp.Choices[0].Message.Content)
	if strings.HasPrefix(raw, "```") && strings.HasSuffix(raw, "```") {
		_, raw, _ = strings.Cut(raw, "\n")
		raw = strings.TrimSpace(strings.TrimSuffix(raw, "```"))
	}
	var result ChatDecision
	if err = json.Unmarshal([]byte(raw), &result); err != nil {
		return result, ErrChatResponse
	}
	return result, nil
}
