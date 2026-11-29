package forecast

import (
	"regexp"
	"strings"
	"unicode"
)

var chatObservation = regexp.MustCompile(` (сон|сна|сну|сне|сном|спал[аи]?|сплю|выспа[а-яё]*|засыпа[а-яё]*|засну[а-яё]*|просну[а-яё]*|ложил[а-яё]*|шаг[а-яё]*|экран[а-яё]*|телефон[а-яё]*|разблокиров[а-яё]*|приложени[а-яё]*|привыч[а-яё]*|режим[а-яё]*|(?:само)?чувств[а-яё]*|настроени[а-яё]*|активност[а-яё]*|отвлека[а-яё]*|данн[а-яё]*|наблюдени[а-яё]*|день|дн[яеёи][а-яё]*|недел[а-яё]*) `)
var chatPersonal = regexp.MustCompile(` (я|мне|меня|мной|мой|мо[еяиюё]|моих|моим|моими|мо[её]м|моего|мое[йю]|себ[яе]|сво[йеяиюё][а-яё]*|сегодня[а-яё]*|вчера[а-яё]*|позавчера|обычно|личн[а-яё]*|за неделю|за месяц|этот день|эту неделю|прошлую неделю) `)
var chatFollowup = regexp.MustCompile(`^(а (вчера|сегодня|позавчера|утром|вечером|на прошлой неделе)|почему|как так|подробнее|что это значит|сравни с (вчера|прошлой неделей))$`)
var chatTone = regexp.MustCompile(`^(?:пожалуйста )?(?:говори|отвечай|обращайся)(?: (?:ко мне|со мной))? (?:на (?:ты|вы)|в (?:мужском|женском|среднем) роде)(?: пожалуйста)?$`)
var chatSentenceEnd = regexp.MustCompile(`[.!?]+(?:[ \t]+|$)|[\r\n]+`)

func chatWords(text string) string {
	return strings.Join(strings.FieldsFunc(strings.ToLower(text), func(r rune) bool {
		return !unicode.IsLetter(r) && !unicode.IsNumber(r)
	}), " ")
}

func isChatObservation(part string) bool {
	return chatObservation.MatchString(" "+part+" ") && chatPersonal.MatchString(" "+part+" ")
}

// Keep the current observation request and explicit address preferences. Related
// short followups need a prior user observation rather than an assistant reply alone.
func scopedChatMessage(text string, history []ChatLine) string {
	switch strings.TrimSpace(strings.ToLower(text)) {
	case strings.ToLower(chatDataAccess), strings.ToLower(chatPastDays):
		return text
	}
	var parts []string
	start := 0
	for _, end := range chatSentenceEnd.FindAllStringIndex(text, -1) {
		parts = append(parts, strings.TrimSpace(text[start:end[1]]))
		start = end[1]
	}
	parts = append(parts, strings.TrimSpace(text[start:]))
	var accepted []string
	for _, part := range parts {
		words := chatWords(part)
		if isChatObservation(words) || chatTone.MatchString(words) {
			accepted = append(accepted, part)
		}
	}
	if len(accepted) == 0 && chatFollowup.MatchString(chatWords(text)) {
		for i := len(history) - 1; i >= 0; i-- {
			if history[i].Role == "user" && isChatObservation(chatWords(history[i].Text)) {
				return text
			}
		}
	}
	return strings.Join(accepted, " ")
}
