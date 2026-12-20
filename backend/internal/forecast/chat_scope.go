package forecast

import (
	"regexp"
	"strings"
	"unicode"
)

var chatObservation = regexp.MustCompile(` (сон|сна|сну|сне|сном|спал[аи]?|сплю|спать|выспа[а-яё]*|засыпа[а-яё]*|засну[а-яё]*|просну[а-яё]*|ложиться|ложил[а-яё]*|шаг[а-яё]*|экран[а-яё]*|телефон[а-яё]*|разблокиров[а-яё]*|приложени[а-яё]*|привыч[а-яё]*|режим[а-яё]*|(?:само)?чувств[а-яё]*|настроени[а-яё]*|активност[а-яё]*|отвлека[а-яё]*|данн[а-яё]*|наблюдени[а-яё]*|показател[а-яё]*|день|дн[яеёи][а-яё]*|недел[а-яё]*) `)
var chatPersonal = regexp.MustCompile(` (я|мне|меня|мной|мой|мо[еяиюё]|моих|моим|моими|мо[её]м|моего|мое[йю]|себ[яе]|сво[йеяиюё][а-яё]*|сегодня[а-яё]*|вчера[а-яё]*|позавчера|обычно|личн[а-яё]*|за неделю|за месяц|этот день|эту неделю|прошлую неделю) `)
var chatActivity = regexp.MustCompile(` (работ[а-яё]*|смен[а-яё]*|уч[её]б[а-яё]*|уч[еи]л[а-яё]*|урок[а-яё]*|заняти[а-яё]*|хобби|увлечени[а-яё]*|трениров[а-яё]*|прогул[а-яё]*|план[а-яё]*) `)
var chatTime = regexp.MustCompile(` (сколько|время|времен[а-яё]*|час(?:а|ов|ы)?|минут[а-яё]*|подсч[её]т[а-яё]*|распредел[а-яё]*|расписани[а-яё]*|ночью|ночами) `)
var chatTracking = regexp.MustCompile(` (уч[её]т[а-яё]*|учитыва[а-яё]*|учт[а-яё]*|счита[а-яё]*|подсч[её]т[а-яё]*|разбор[а-яё]*|статистик[а-яё]*) `)
var chatPersonalState = regexp.MustCompile(` (устал|устала|усталость|разбит[а-яё]*|без сил|нет сил|сил нет|сонлив[а-яё]*|тревож[а-яё]*|бодрост[а-яё]*|вымота[а-яё]*) `)
var chatShortObservation = regexp.MustCompile(`^(?:как (?:со сном|со шагами|с шагами|с экранным временем|спалось|прош[её]л день|прошла неделя)|что по (?:сну|шагам|экранному времени)|сколько (?:шагов|экранного времени)|(?:совсем )?не выспал(?:ся|ась))(?: (?:сегодня|вчера|позавчера|за неделю))?$`)
var chatAdviceRequest = regexp.MustCompile(` (посоветуй|посоветуешь|порекомендуй|порекомендуешь|дай совет|можешь дать совет|подскажи как|что попробовать|что мне попробовать|как мне) `)
var chatAdviceGoal = regexp.MustCompile(` (раньше|позже|меньше|больше|чаще|реже|улучш[а-яё]*|сократ[а-яё]*|залипа[а-яё]*|налад[а-яё]*|сниз[а-яё]*|увелич[а-яё]*) `)
var chatAdviceFollowup = regexp.MustCompile(`^(?:и )?(?:что (?:мне )?(?:посоветуешь|порекомендуешь|попробовать|изменить|сделать|делать)(?: дальше)?|(?:дай|можешь дать) совет|(?:есть|можешь дать) какой нибудь совет|как (?:мне |это )?(?:улучшить|изменить|исправить))(?: пожалуйста)?$`)
var chatActivityDetail = regexp.MustCompile(`^(?:(?:сегодня|вчера|завтра|обычно) )?(?:у меня|я (?:сегодня|вчера|завтра|обычно)) `)
var chatFollowup = regexp.MustCompile(`^(?:а )?(?:вчера|сегодня|позавчера|утром|вечером|на прошлой неделе|в (?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)|почему(?: ты так (?:думаешь|считаешь))?|как так|подробнее|можно подробнее|расскажи подробнее|что это значит|как это понять|что с этим делать|что можно улучшить|сравни с (?:вчера|прошлой неделей))$`)
var chatTone = regexp.MustCompile(`^(?:пожалуйста )?(?:говори|отвечай|обращайся)(?: (?:ко мне|со мной))? (?:на (?:ты|вы)|в (?:мужском|женском|среднем) роде)(?: пожалуйста)?$`)
var chatSentenceEnd = regexp.MustCompile(`[.!?]+(?:[ \t]+|$)|[\r\n]+`)

func chatWords(text string) string {
	return strings.Join(strings.FieldsFunc(strings.ToLower(text), func(r rune) bool {
		return !unicode.IsLetter(r) && !unicode.IsNumber(r)
	}), " ")
}

func isChatObservation(part string) bool {
	if preparedChatFocus(part) != "" {
		return true
	}
	words := " " + part + " "
	personal := chatPersonal.MatchString(words)
	if chatShortObservation.MatchString(part) || personal && chatPersonalState.MatchString(words) {
		return true
	}
	if chatObservation.MatchString(words) && (personal || chatAdviceRequest.MatchString(words) && chatAdviceGoal.MatchString(words)) {
		return true
	}
	if !chatActivity.MatchString(words) {
		return false
	}
	return chatTime.MatchString(words) && (personal || chatTracking.MatchString(words))
}

// Keep observations, related activity details, and address preferences. Short followups
// need an observation in the current message or in a previous user message.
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
	words := make([]string, len(parts))
	observations := make([]bool, len(parts))
	related := false
	for i, part := range parts {
		words[i] = chatWords(part)
		observations[i] = !isExplicitOffTopic(strings.ToLower(strings.Join(strings.Fields(part), " "))) && isChatObservation(words[i])
		related = related || observations[i]
	}
	hasContext := related
	if !hasContext {
		for _, line := range history {
			if line.Role == "user" && isChatObservation(chatWords(line.Text)) {
				hasContext = true
				break
			}
		}
	}
	var accepted []string
	for i, part := range parts {
		if observations[i] || chatTone.MatchString(words[i]) ||
			hasContext && (chatFollowup.MatchString(words[i]) || chatAdviceFollowup.MatchString(words[i])) ||
			related && !strings.Contains(part, "?") && chatActivityDetail.MatchString(words[i]) && chatActivity.MatchString(" "+words[i]+" ") {
			accepted = append(accepted, part)
		}
	}
	return strings.Join(accepted, " ")
}
