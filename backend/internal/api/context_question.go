package api

import (
	"encoding/json"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/go-chi/chi/v5"
)

type contextQuestionDTO struct {
	ID     string `json:"question_id"`
	Date   string `json:"date"`
	Text   string `json:"text"`
	Status string `json:"status"`
}

type contextQuestionResponse struct {
	Question *contextQuestionDTO `json:"question"`
}

func (h *Handler) ActiveContextQuestion(w http.ResponseWriter, r *http.Request) {
	q, err := h.questions.Active(r.Context(), userIDFrom(r))
	writeContextQuestion(w, q, err)
}

func (h *Handler) ContextQuestion(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(chi.URLParam(r, "id"), 10, 64)
	if err != nil || id < 1 {
		writeError(w, http.StatusBadRequest, "invalid question id")
		return
	}
	q, err := h.questions.ByID(r.Context(), userIDFrom(r), id)
	writeContextQuestion(w, q, err)
}

func writeContextQuestion(w http.ResponseWriter, q *repo.ContextQuestion, err error) {
	if err != nil {
		slog.Error("read context question", "err", err)
		writeError(w, http.StatusInternalServerError, "question unavailable")
		return
	}
	out := contextQuestionResponse{}
	if q != nil {
		status := "open"
		if q.Answer != nil {
			status = "answered"
		} else if !q.ExpiresAt.After(time.Now()) {
			status = "expired"
		}
		out.Question = &contextQuestionDTO{ID: strconv.FormatInt(q.ID, 10), Date: q.Date.Format(time.DateOnly), Text: q.Text, Status: status}
	}
	writeJSON(w, http.StatusOK, out)
}

func (h *Handler) AnswerContextQuestion(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(chi.URLParam(r, "id"), 10, 64)
	var req struct {
		RequestID string `json:"request_id"`
		Text      string `json:"text"`
	}
	if err != nil || id < 1 || json.NewDecoder(r.Body).Decode(&req) != nil {
		writeError(w, http.StatusBadRequest, "invalid answer")
		return
	}
	text := strings.TrimSpace(req.Text)
	requestID := strings.TrimSpace(req.RequestID)
	if requestID == "" || len(requestID) > 64 || text == "" || utf8.RuneCountInString(text) > 1000 {
		writeError(w, http.StatusBadRequest, "invalid answer")
		return
	}
	accepted, err := h.questions.Answer(r.Context(), userIDFrom(r), id, requestID, text)
	if err != nil {
		slog.Error("answer context question", "err", err)
		writeError(w, http.StatusInternalServerError, "answer unavailable")
		return
	}
	writeJSON(w, http.StatusOK, struct {
		Accepted bool `json:"accepted"`
	}{Accepted: accepted})
}
