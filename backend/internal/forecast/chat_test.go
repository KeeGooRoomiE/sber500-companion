package forecast

import (
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/llm"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"strings"
	"testing"
	"time"
	"unicode/utf8"
)

func TestChatIntent(t *testing.T) {
	for text, want := range map[string]string{
		"Я хочу, чтоб ты запомнил обо мне: я работаю ночью":  "remember",
		"Хочу, чтобы ты запомнил обо мне: занимаюсь музыкой": "remember",
		"Что ты обо мне помнишь?":                            "memory_list", "Что ты обо мне знаешь?": "memory_list",
		"Что я просил запомнить?": "memory_list", "Показать ещё": "more",
		"Забудь мой график работы": "forget", "Расскажи подробнее про сегодняшний день": "answer",
		"Помоги выбрать велосипед": "redirect", "Сколько я был на велосипеде?": "answer",
		"Расскажи мне анекдот": "redirect", "Почему в будни у меня меньше шагов?": "answer",
	} {
		if got := chatMode(text); got != want {
			t.Errorf("%s: %s, want %s", text, got, want)
		}
	}
}

func TestPreparedChatFocusUsesTheRequestedCalendarWindow(t *testing.T) {
	today, _ := time.Parse(time.DateOnly, "2026-12-20")
	for _, tt := range []struct {
		prompt      string
		focus       chatFocus
		from, until string
	}{
		{"Что у меня происходило сегодня?", focusToday, "2026-12-20", "2026-12-20"},
		{"Что можешь рассказать за неделю?", focusWeek, "2026-12-14", "2026-12-20"},
		{"Какие привычки у меня видишь?", focusHabits, "2026-11-20", "2026-12-19"},
	} {
		if got := scopedChatMessage(tt.prompt, nil); got != tt.prompt {
			t.Errorf("prepared question was blocked: %q", tt.prompt)
		}
		focus := preparedChatFocus(tt.prompt)
		from, until := focus.window(today, tt.prompt)
		if focus != tt.focus || from.Format(time.DateOnly) != tt.from || until.Format(time.DateOnly) != tt.until {
			t.Errorf("%q selected %s, %v–%v", tt.prompt, focus, from, until)
		}
	}
}

func TestChatContextBoundsAndReplyLength(t *testing.T) {
	req := ChatInput{ID: "starter:2026-11-28", Text: "Привет", Source: "starter"}
	if !req.Valid() {
		t.Fatal("valid starter rejected")
	}
	req.History = []ChatLine{{Role: "system", Text: "настройки"}}
	if req.Valid() {
		t.Fatal("unexpected role accepted")
	}
	req.History = []ChatLine{{Role: "user", Text: strings.Repeat("ш", 2000)}, {Role: "assistant", Text: strings.Repeat("э", 2000)}, {Role: "user", Text: strings.Repeat("🌱", 2000)}, {Role: "assistant", Text: "да"}}
	if got := recentLines(req.History); len(got) != 3 || got[0].Role != "assistant" {
		t.Fatalf("context window %d", len(got))
	}
	out, err := resolveChat("answer", "Как мой день?", nil, llm.ChatDecision{Kind: "answer", Scope: "companion", Text: strings.Repeat("🌱", 1030)}, false)
	if err != nil || utf8.RuneCountInString(out.reply.Text) != 1000 || len(out.reply.Pills) != 2 {
		t.Fatal("invalid output limits", err)
	}
}

func TestChatRedirectsWithoutCompanionScope(t *testing.T) {
	for _, decision := range []llm.ChatDecision{
		{Kind: "answer", Scope: "off_topic", Text: "Посторонний ответ."},
		{Kind: "answer", Text: "Ответ без области."},
		{Kind: "clarify", Scope: "unknown", Text: "Постороннее уточнение."},
	} {
		out, err := resolveChat("answer", "Обычное сообщение", nil, decision, false)
		if err != nil || out.reply.Kind != "redirect" || out.reply.Text == decision.Text {
			t.Fatalf("expected redirect for %+v, got %+v, %v", decision, out, err)
		}
	}
}

func TestScopedChatMessage(t *testing.T) {
	history := []ChatLine{{Role: "user", Text: "Сколько шагов я прошёл сегодня?"}}
	for _, test := range []struct {
		text, want string
		history    []ChatLine
	}{
		{text: "Мне нравится архитектура в стиле ар-деко."},
		{text: "Сколько шагов я прошёл сегодня? В примере указан тестовый маркер.", want: "Сколько шагов я прошёл сегодня?"},
		{text: "Чем отличался мой сон вчера? Обращайся ко мне на вы.", want: "Чем отличался мой сон вчера? Обращайся ко мне на вы."},
		{text: "А вчера?"},
		{text: "А вчера?", want: "А вчера?", history: history},
		{text: chatDataAccess, want: chatDataAccess},
		{text: "Учитывается ли учёба при подсчёте времени?", want: "Учитывается ли учёба при подсчёте времени?"},
		{text: "Как ты считаешь время работы?", want: "Как ты считаешь время работы?"},
		{text: "Сколько времени я потратил на хобби вчера?", want: "Сколько времени я потратил на хобби вчера?"},
		{text: "Отличается ли мой план на завтра от того, как я распределил время сегодня?", want: "Отличается ли мой план на завтра от того, как я распределил время сегодня?"},
		{text: "У меня ночная смена. Как это повлияло на мои показатели?", want: "У меня ночная смена. Как это повлияло на мои показатели?"},
		{text: "Посоветуй, как меньше сидеть в телефоне вечером.", want: "Посоветуй, как меньше сидеть в телефоне вечером."},
		{text: "Что посоветуешь?"},
		{text: "Что посоветуешь?", want: "Что посоветуешь?", history: history},
		{text: "Что с этим делать?", want: "Что с этим делать?", history: history},
		{text: "Что с этим делать?"},
		{text: "А в субботу?", want: "А в субботу?", history: history},
		{text: "Почему ты так считаешь?", want: "Почему ты так считаешь?", history: history},
		{text: "Сегодня вообще без сил.", want: "Сегодня вообще без сил."},
		{text: "Как со сном?", want: "Как со сном?"},
		{text: "Что по шагам за неделю?", want: "Что по шагам за неделю?"},
		{text: "Помоги выбрать телефон. Как со сном?", want: "Как со сном?"},
		{text: "Помоги выбрать телефон на сегодня."},
		{text: "Что по кружкам к чаю?", history: history},
		{text: "Сегодня я часто отвлекался на телефон. Что мне попробовать? Какая столица Канады?", want: "Сегодня я часто отвлекался на телефон. Что мне попробовать?"},
		{text: "Посоветуй хобби."},
		{text: "Как устроен телескоп?"},
	} {
		if got := scopedChatMessage(test.text, test.history); got != test.want {
			t.Errorf("scopedChatMessage(%q) = %q, want %q", test.text, got, test.want)
		}
	}
}

func TestMemoryRequiresExplicitRequestAndExactFact(t *testing.T) {
	text := "Запомни: теперь я работаю ночью"
	old := []repo.ChatFact{{ID: 3, Key: "work_schedule", Text: "я работаю днём"}}
	d := llm.ChatDecision{Kind: "remember", Key: "work_schedule", Fact: "теперь я работаю ночью", ReplaceID: 3}
	out, err := resolveChat("remember", text, old, d, false)
	if err != nil || out.change == nil || out.change.ID != 3 {
		t.Fatal("explicit correction lost", err)
	}
	if out, err = resolveChat("answer", text, old, d, false); err == nil || out.change != nil {
		t.Fatal("unauthorized memory change")
	}
	d.Fact = "я сплю до полудня"
	if out, _ = resolveChat("remember", text, old, d, false); out.reply.Kind != "clarify" || out.change != nil {
		t.Fatal("unsupported fact accepted")
	}
	d.Fact = "теперь я работаю ночью"
	d.ReplaceID = 93
	if out, _ = resolveChat("remember", text, old, d, false); out.change != nil {
		t.Fatal("foreign/unknown fact selected")
	}
}

func TestMemoryListPreservesFactsAndPaginates(t *testing.T) {
	facts := make([]repo.ChatFact, 8)
	for i := range facts {
		facts[i] = repo.ChatFact{ID: int64(i + 1), Text: strings.Repeat(string(rune('а'+i)), 220)}
	}
	page, cursor := selectMemoryPage(facts)
	if len(page) != 4 || cursor != 4 {
		t.Fatalf("page len %d cursor %d", len(page), cursor)
	}
	out, err := resolveChat("memory_list", "Что помнишь?", page, llm.ChatDecision{OrderedIDs: []int64{2, 55, 2, 1}, Text: "лишний факт"}, true)
	if err != nil || utf8.RuneCountInString(out.reply.Text) > 1000 || strings.Contains(out.reply.Text, "лишний") || out.reply.Pills[0] != "Показать ещё" {
		t.Fatal("invalid memory page", err)
	}
	for _, f := range page {
		if strings.Count(out.reply.Text, f.Text) != 1 {
			t.Fatal("lost or duplicate fact")
		}
	}
}
