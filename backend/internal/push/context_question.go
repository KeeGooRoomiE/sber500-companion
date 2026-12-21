package push

import (
	"context"
	"log/slog"
	"strconv"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/analytics"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
)

func StartContextQuestions(ctx context.Context, sender *Sender, questions *repo.ContextQuestionRepo) {
	if sender == nil {
		return
	}
	go func() {
		ticker := time.NewTicker(time.Minute)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				sendContextQuestions(ctx, sender, questions)
			}
		}
	}()
}

func sendContextQuestions(ctx context.Context, sender *Sender, questions *repo.ContextQuestionRepo) {
	for range 30 {
		target, id, expires, err := questions.ClaimPush(ctx)
		if err != nil {
			if ctx.Err() == nil {
				slog.Warn("claim context question push", "err", err)
			}
			return
		}
		if id == 0 {
			return
		}
		ttl := time.Until(expires)
		if ttl <= 0 {
			continue
		}
		key := strconv.FormatInt(id, 10)
		sender.Send(ctx, []repo.PushTarget{target}, Message{
			Title: "Companion", Body: "Есть вопрос про твой день",
			QuestionID: key, TTL: ttl,
		}, analytics.TriggerScheduled)
	}
}
