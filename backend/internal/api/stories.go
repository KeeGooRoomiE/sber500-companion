package api

import (
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
)

const (
	whatsNew120ID  = "whats-new-1-2-0"
	whatsNew120Ver = "1.2.0"
	whatsNewWindow = 7 * 24 * time.Hour
)

type StorySchedule struct {
	Enabled         bool   `json:"enabled"`
	PublishedAt     string `json:"published_at"`
	StartsAt        string `json:"starts_at"`
	EndsAt          string `json:"ends_at"`
	MinObservedDays int    `json:"min_observed_days"`
}

type storyCover struct {
	ID         string `json:"id"`
	Title      string `json:"title"`
	Cover      string `json:"cover"`
	Version    string `json:"version"`
	ValidForMS int64  `json:"valid_for_ms"`
}

type storyCard struct {
	Title  string      `json:"title"`
	Body   string      `json:"body"`
	Where  string      `json:"where"`
	Theme  string      `json:"theme,omitempty"`
	Metric string      `json:"metric,omitempty"`
	Facts  []storyFact `json:"facts,omitempty"`
}

type storyFact struct {
	Label string `json:"label"`
	Value string `json:"value"`
}

type storyDetail struct {
	storyCover
	Cards      []storyCard `json:"cards"`
	Exportable bool        `json:"exportable,omitempty"`
}

var whatsNew120Cards = []storyCard{
	{
		Title: "Что повлияло на твой день",
		Body:  "Оценка дня по-прежнему сохраняется одним тапом. После неё можно отметить несколько факторов или добавить своё уточнение.",
		Where: "Главная · Как прошёл день?",
	},
	{
		Title: "У прогноза есть продолжение",
		Body:  "Если утром ты впервые разблокировал телефон позже обычного, Companion вечером проверит, каким оказалось экранное время к этому часу.",
		Where: "Вечернее напоминание · Разбор дня",
	},
	{
		Title: "Один вопрос по ситуации",
		Body:  "Если экранного времени больше обычного, а разблокировок меньше, Companion уточнит, что заняло время у экрана. Ответ попадёт в разбор дня.",
		Where: "Главная · Есть вопрос про твой день",
	},
	{
		Title: "Уведомления в привычное время",
		Body:  "Выбери удобное окно для прогноза и чек-ина. Companion подберёт время внутри окна по твоей активности. Можно оставить точное время.",
		Where: "Профиль · Утренний прогноз и вечерний чек-ин",
	},
}

func availableWhatsNew120(now time.Time, version string, schedule StorySchedule) *storyCover {
	version = strings.TrimSpace(version)
	if !schedule.Enabled || (version != whatsNew120Ver && version != whatsNew120Ver+"-a9") {
		return nil
	}
	published, err := time.Parse(time.RFC3339, schedule.PublishedAt)
	if err != nil || now.Before(published) {
		return nil
	}
	remaining := published.Add(whatsNewWindow).Sub(now).Milliseconds()
	if remaining <= 0 {
		return nil
	}
	return &storyCover{
		ID: whatsNew120ID, Title: "Что нового?", Cover: "companion", Version: whatsNew120Ver, ValidForMS: remaining,
	}
}

func (h *Handler) ListStories(w http.ResponseWriter, r *http.Request) {
	covers := []storyCover{}
	now, version, config := time.Now(), r.URL.Query().Get("version"), currentConfig()
	if cover := availableWhatsNew120(now, version, config.Stories[whatsNew120ID]); cover != nil {
		covers = append(covers, *cover)
	}
	w.Header().Set("Cache-Control", "no-store")
	recap, err := h.yearRecap(r.Context(), userIDFrom(r), now, version, config.Stories[yearRecapID])
	if err != nil {
		slog.Warn("year recap unavailable", "err", err)
	} else if recap != nil {
		covers = append(covers, recap.storyCover)
	}
	writeJSON(w, http.StatusOK, struct {
		Stories []storyCover `json:"stories"`
	}{covers})
}

func (h *Handler) GetStory(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	now, version, config := time.Now(), r.URL.Query().Get("version"), currentConfig()
	var detail *storyDetail
	switch chi.URLParam(r, "id") {
	case whatsNew120ID:
		if cover := availableWhatsNew120(now, version, config.Stories[whatsNew120ID]); cover != nil {
			detail = &storyDetail{storyCover: *cover, Cards: whatsNew120Cards}
		}
	case yearRecapID:
		recap, err := h.yearRecap(r.Context(), userIDFrom(r), now, version, config.Stories[yearRecapID])
		if err != nil {
			slog.Warn("year recap unavailable", "err", err)
			writeError(w, http.StatusServiceUnavailable, "story unavailable")
			return
		}
		detail = recap
	}
	if detail == nil {
		writeError(w, http.StatusNotFound, "story unavailable")
		return
	}
	writeJSON(w, http.StatusOK, detail)
}
