package api

import (
	"context"
	_ "embed"
	"log/slog"
	"net/http"
	"os"
	"sync"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/clock"
)

//go:embed user_behaviour.sql
var userBehaviourSQL string

const userBehaviourTTL = 20 * time.Minute

// UserBehaviour serves aggregates only. Cache one snapshot across requests so a public
// dashboard cannot start a separate 28-day database scan for every visitor.
type UserBehaviour struct {
	origin string
	build  func(context.Context) ([]byte, error)
	mu     sync.Mutex
	data   []byte
	at     time.Time
}

func NewUserBehaviour(db *pgxpool.Pool, devIDs []string) *UserBehaviour {
	origin := os.Getenv("METRICS_ALLOWED_ORIGIN")
	if origin == "" {
		origin = "*"
	}
	if devIDs == nil {
		devIDs = []string{}
	}
	return &UserBehaviour{origin: origin, build: func(ctx context.Context) ([]byte, error) {
		var data []byte
		err := db.QueryRow(ctx, userBehaviourSQL, devIDs, clock.Location().String()).Scan(&data)
		return data, err
	}}
}

func (h *UserBehaviour) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Access-Control-Allow-Origin", h.origin)
	w.Header().Set("Access-Control-Allow-Methods", "GET, OPTIONS")
	w.Header().Set("Access-Control-Allow-Headers", "Content-Type")
	if r.Method == http.MethodOptions {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.data == nil || time.Since(h.at) >= userBehaviourTTL {
		ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
		data, err := h.build(ctx)
		cancel()
		if err != nil {
			slog.Error("user behaviour compute", "err", err)
			writeError(w, http.StatusServiceUnavailable, "user behaviour unavailable")
			return
		}
		h.data, h.at = data, time.Now()
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(h.data)
}
