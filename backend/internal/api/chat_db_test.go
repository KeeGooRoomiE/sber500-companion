package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/analytics"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/clock"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/forecast"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/llm"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/prompts"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/go-chi/chi/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Uses only a supplied test database with migrations applied; the model is a local fixture.
// The IDs issued by /register isolate each run without truncating any tables.
func TestChatFlowOnDatabase(t *testing.T) {
	url := os.Getenv("TEST_DATABASE_URL")
	if url == "" {
		t.Skip("TEST_DATABASE_URL not set")
	}
	ctx := context.Background()
	db, err := pgxpool.New(ctx, url)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	var attempts atomic.Int32
	fixture := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		attempts.Add(1)
		var request struct{ Messages []struct{ Content string } }
		if err := json.NewDecoder(r.Body).Decode(&request); err != nil {
			t.Error(err)
			return
		}
		if len(request.Messages) != 2 || !strings.HasSuffix(request.Messages[0].Content, "\nСообщение от пользователя:") {
			t.Error("chat user message marker missing from the preprompt")
			return
		}
		var input struct {
			Mode         string
			Source       string
			Facts        []repo.ChatFact
			Message      string
			History      []forecast.ChatLine
			Observations struct {
				Focus string `json:"focus"`
				From  string `json:"from"`
				AsOf  string `json:"as_of"`
				Days  []struct{ Date string }
			}
		}
		if err := json.Unmarshal([]byte(request.Messages[1].Content), &input); err != nil {
			t.Error(err)
			return
		}
		if strings.Contains(input.Message, "выбрать телефон") {
			t.Error("off-topic sentence reached the model")
		}
		if input.Source == "pill" {
			today := clock.Today()
			want := map[string]struct {
				focus       string
				from, until int
				days        []int
			}{
				"Что у меня происходило сегодня?":  {"today", 0, 0, []int{0}},
				"Что можешь рассказать за неделю?": {"week", -6, 0, []int{-3, 0}},
				"Какие привычки у меня видишь?":    {"habits", -30, -1, []int{-8, -3}},
			}[input.Message]
			got := input.Observations
			if got.Focus != want.focus || got.From != today.AddDate(0, 0, want.from).Format(time.DateOnly) ||
				got.AsOf != today.AddDate(0, 0, want.until).Format(time.DateOnly) ||
				len(got.Days) != len(want.days) || len(input.History) != 0 {
				t.Errorf("wrong context for %q: %+v", input.Message, got)
			} else {
				for i, offset := range want.days {
					if got.Days[i].Date != today.AddDate(0, 0, offset).Format(time.DateOnly) {
						t.Errorf("wrong day in %q: %v", input.Message, got.Days)
					}
				}
			}
		}
		decision := llm.ChatDecision{Kind: "answer", Scope: "companion", Text: "Сегодня пока мало данных."}
		switch input.Mode {
		case "remember":
			decision.Kind = "remember"
			decision.Key = "work_schedule"
			decision.Fact = "работаю по ночам"
			if len(input.Facts) > 0 {
				decision.ReplaceID = input.Facts[0].ID
				decision.Fact = "работаю днём"
			}
		case "memory_list":
			if strings.Contains(input.Message, "точно") {
				http.Error(w, "temporary provider failure", http.StatusServiceUnavailable)
				return
			}
			decision.Kind = "memory_list"
		case "forget":
			decision.Kind = "forget"
			if len(input.Facts) > 0 {
				decision.ReplaceID = input.Facts[0].ID
			}
		}
		content, _ := json.Marshal(struct {
			llm.ChatDecision
			Pills []string `json:"pills"`
		}{decision, []string{"Что придумала модель?"}})
		if input.Source == "starter" {
			content = []byte("Ответ без JSON")
		}
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": string(content)}}}, "usage": map[string]int{"prompt_tokens": 100, "completion_tokens": 35}})
	}))
	defer fixture.Close()
	t.Setenv("LLM_API_KEY", "")
	t.Setenv("LLM_BASE_URL", fixture.URL)
	t.Setenv("LLM_FALLBACK_MODELS", "")
	t.Setenv("LLM_DAILY_CAP", "5000")
	logger := analytics.NewLogger(db, nil)
	generator := forecast.NewGenerator(db, repo.NewDailyRepo(db), repo.NewCheckInRepo(db), repo.NewMorningRepo(db), llm.NewClient(), logger, prompts.NewStore(db, map[string]string{prompts.ChatSystem: llm.DefaultChatSystem}))
	r := chi.NewRouter()
	Mount(r, Deps{DB: db, CallLog: logger, Generator: generator})
	post := func(path, token string, body any, code int) []byte {
		t.Helper()
		data, _ := json.Marshal(body)
		req := httptest.NewRequest(http.MethodPost, "/api/v1/"+path, bytes.NewReader(data))
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		w := httptest.NewRecorder()
		r.ServeHTTP(w, req)
		if w.Code != code {
			t.Fatalf("%s returned %d, want %d: %s", path, w.Code, code, w.Body.String())
		}
		return w.Body.Bytes()
	}
	register := func() RegisterResponse {
		var u RegisterResponse
		if err := json.Unmarshal(post("register", "", RegisterRequest{}, 201), &u); err != nil {
			t.Fatal(err)
		}
		return u
	}
	first, second := register(), register()
	msg := func(id, text string) forecast.ChatInput {
		return forecast.ChatInput{ID: id, Text: text, Source: "typed"}
	}
	read := msg("read", "Что ты обо мне помнишь?")
	post("chat", "", read, 401)
	var emptyMemory forecast.ChatReply
	if err := json.Unmarshal(post("chat", second.Token, read, 200), &emptyMemory); err != nil ||
		!strings.Contains(emptyMemory.Text, "Пока у меня нет") ||
		len(emptyMemory.Pills) != 2 || emptyMemory.Pills[1] != "Что ты обо мне помнишь?" ||
		strings.Contains(strings.Join(emptyMemory.Pills, " "), "Что придумала модель?") {
		t.Fatalf("unexpected empty memory reply: %+v, %v", emptyMemory, err)
	}
	save := msg("save", "Я хочу, чтобы ты запомнил обо мне: работаю по ночам")
	firstReply := string(post("chat", first.Token, save, 200))
	calls := attempts.Load()
	if got := string(post("chat", first.Token, save, 200)); got != firstReply || attempts.Load() != calls {
		t.Fatal("non-idempotent replay")
	}
	post("chat", first.Token, msg("save", "Другой вопрос"), 409)
	if got := string(post("chat", first.Token, read, 200)); !strings.Contains(got, "работаю по ночам") {
		t.Fatal("fact missing")
	}
	if got := string(post("chat", first.Token, msg("read_fallback", "Что ты точно обо мне помнишь?"), 200)); !strings.Contains(got, "работаю по ночам") {
		t.Fatal("fact missing during provider failure")
	}
	if got := string(post("chat", second.Token, msg("read_again", read.Text), 200)); strings.Contains(got, "работаю по ночам") {
		t.Fatal("other user's fact")
	}
	post("chat", first.Token, msg("correct", "Запомни, теперь работаю днём"), 200)
	if got := string(post("chat", first.Token, msg("read_again", read.Text), 200)); strings.Contains(got, "ночам") || !strings.Contains(got, "работаю днём") {
		t.Fatal("correction missing")
	}
	post("chat", first.Token, msg("forget", "Забудь мой рабочий график"), 200)
	if got := string(post("chat", first.Token, msg("read_final", read.Text), 200)); !strings.Contains(got, "Пока у меня нет") {
		t.Fatal("deletion missing")
	}
	calls = attempts.Load()
	if got := string(post("chat", first.Token, msg("offtopic", "Расскажи мне анекдот"), 200)); !strings.Contains(got, "Давай поговорим о тебе") || attempts.Load() != calls {
		t.Fatal("off-topic handling")
	}
	starter := msg("start", "Расскажи подробнее про сегодняшний день")
	starter.Source = "starter"
	if got := string(post("chat", first.Token, starter, 200)); !strings.Contains(got, "мало данных") || attempts.Load() != calls {
		t.Fatal("empty observations")
	}
	if got := string(post("chat", first.Token, msg("mixed", "Помоги выбрать телефон. Как со сном?"), 200)); !strings.Contains(got, "мало данных") || attempts.Load() != calls+1 {
		t.Fatal("mixed message lost the question about sleep")
	}
	starter.ID = "start_with_observations"
	starter.Date = clock.Today().Format("2006-01-02")
	screen, steps := 42, 960
	post("data/passive", first.Token, PassiveDataRequest{Date: starter.Date, ScreenMin: &screen, Steps: &steps}, 204)
	calls = attempts.Load()
	fallback := string(post("chat", first.Token, starter, 200))
	if !strings.Contains(fallback, "42 мин") || !strings.Contains(fallback, "960") || attempts.Load() != calls+1 {
		t.Fatal("starter with observations failed after invalid model response")
	}
	if got := string(post("chat", first.Token, starter, 200)); got != fallback || attempts.Load() != calls+1 {
		t.Fatal("starter fallback was not replayed")
	}
	for _, ago := range []int{3, 8, 31} {
		post("data/passive", first.Token, PassiveDataRequest{
			Date: clock.Today().AddDate(0, 0, -ago).Format(time.DateOnly), ScreenMin: &screen,
		}, 204)
	}
	for id, text := range map[string]string{
		"pill_today":  "Что у меня происходило сегодня?",
		"pill_week":   "Что можешь рассказать за неделю?",
		"pill_habits": "Какие привычки у меня видишь?",
	} {
		pill := msg(id, text)
		pill.Source = "pill"
		pill.History = []forecast.ChatLine{{Role: "user", Text: "Покажи мои шаги вчера."}}
		var reply forecast.ChatReply
		if err := json.Unmarshal(post("chat", first.Token, pill, 200), &reply); err != nil || reply.Kind != "answer" {
			t.Fatalf("prepared question %q failed: %+v, %v", text, reply, err)
		}
	}
	var charged int32
	if err := db.QueryRow(ctx, "SELECT count(*) FROM chat_model_usage WHERE user_id IN ($1,$2)", first.UserID, second.UserID).Scan(&charged); err != nil || charged != attempts.Load() {
		t.Fatal("attempt accounting", charged, attempts.Load(), err)
	}
}
