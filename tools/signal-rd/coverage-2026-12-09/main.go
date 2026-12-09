package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/signals"
	"os"
	"sort"
	"strings"
	"time"
)

type Row struct {
	User       string          `json:"u"`
	Date       string          `json:"date"`
	Registered string          `json:"reg"`
	Sleep      *int            `json:"sleep"`
	Bed        *string         `json:"bed"`
	Wake       *string         `json:"wake"`
	Steps      *int            `json:"steps"`
	Screen     *int            `json:"screen"`
	Unlocks    *int            `json:"unlocks"`
	First      *string         `json:"first"`
	Last       *string         `json:"last"`
	Apps       []repo.AppUsage `json:"apps"`
	Battery    *int            `json:"battery"`
	HU         []int           `json:"hu"`
	HS         []int           `json:"hs"`
	HT         []int           `json:"ht"`
	Work       string          `json:"work"`
	Fetched    bool            `json:"fetched"`
}
type V struct {
	count int
	sum   float64
}
type Pair struct{ A, B V }

func (v *V) add(p *int, min, max int) {
	if p != nil && *p >= min && *p <= max {
		v.count++
		v.sum += float64(*p)
	}
}

var counts = map[string]int{}
var reached = map[string]int{}
var daysCount = map[string]int{}
var users, days, received, eligible int
var screen, sleep, steps, unlocks []float64
var first string

func median(v []float64) float64 {
	if len(v) == 0 {
		return 0
	}
	sort.Float64s(v)
	n := len(v)
	if n%2 == 1 {
		return v[n/2]
	}
	return (v[n/2-1] + v[n/2]) / 2
}
func report(k string, v []float64) {
	pos, neg := 0, 0
	var total float64
	for _, x := range v {
		total += x
		if x > 0 {
			pos++
		}
		if x < 0 {
			neg++
		}
	}
	if len(v) > 0 {
		fmt.Printf("динамика|%s|%d|%.2f|%.2f|%d|%d\n", k, len(v), total/float64(len(v)), median(v), pos, neg)
	}
}
func main() {
	today, e := time.Parse("2006-01-02", os.Args[1])
	if e != nil {
		panic(e)
	}
	start := today.AddDate(0, 0, -30)
	first = start.Format("2006-01-02")
	split := today.AddDate(0, 0, -14)
	pairStart := today.AddDate(0, 0, -28)
	sc := bufio.NewScanner(os.Stdin)
	sc.Buffer(make([]byte, 4096), 10*1024*1024)
	var rows []Row
	last := ""
	flush := func() {
		if len(rows) == 0 {
			return
		}
		signalsSeen := map[string]bool{}
		got := map[string]bool{}
		var history []*repo.DailyData
		had := false
		var a, b, c, d Pair
		for _, r := range rows {
			day, err := time.Parse("2006-01-02", r.Date)
			if err != nil {
				panic(err)
			}
			x := &repo.DailyData{Date: day, SleepMin: r.Sleep, Bedtime: r.Bed, Wakeup: r.Wake, Steps: r.Steps, ScreenMin: r.Screen, Unlocks: r.Unlocks, FirstUnlock: r.First, LastUnlock: r.Last, TopApps: r.Apps, BatteryMorning: r.Battery, HourlyUnlocks: r.HU, HourlyScreen: r.HS, HourlySteps: r.HT}
			history = append(history, x)
			if len(history) > 7 {
				history = history[len(history)-7:]
			}
			if !day.Before(start) && day.Before(today) && r.Date >= r.Registered {
				had = true
				days++
				if len(history) >= 3 {
					eligible++
				}
				if r.Fetched {
					received++
				}
				wa := map[string]bool{}
				for _, k := range strings.Split(r.Work, ",") {
					if k != "" {
						wa[strings.TrimSpace(k)] = true
					}
				}
				for _, sig := range signals.ForLastDay(history, wa, func(p string) string { return p }) {
					signalsSeen[sig.Key] = true
					daysCount[sig.Key]++
					if r.Fetched {
						got[sig.Key] = true
					}
				}
			}
			if !day.Before(pairStart) && day.Before(today) && r.Date >= r.Registered {
				if day.Before(split) {
					a.A.add(r.Screen, 15, 1440)
					b.A.add(r.Sleep, 1, 1440)
					c.A.add(r.Steps, 1, 100000)
					d.A.add(r.Unlocks, 1, int(^uint(0)>>1))
				} else {
					a.B.add(r.Screen, 15, 1440)
					b.B.add(r.Sleep, 1, 1440)
					c.B.add(r.Steps, 1, 100000)
					d.B.add(r.Unlocks, 1, int(^uint(0)>>1))
				}
			}
		}
		if had {
			users++
			for k := range signalsSeen {
				counts[k]++
			}
			for k := range got {
				reached[k]++
			}
		}
		for _, t := range []struct {
			p Pair
			v *[]float64
		}{{a, &screen}, {b, &sleep}, {c, &steps}, {d, &unlocks}} {
			if t.p.A.count >= 5 && t.p.B.count >= 5 {
				*t.v = append(*t.v, t.p.B.sum/float64(t.p.B.count)-t.p.A.sum/float64(t.p.A.count))
			}
		}
		rows = nil
	}
	for sc.Scan() {
		var r Row
		if err := json.Unmarshal(sc.Bytes(), &r); err != nil {
			panic(err)
		}
		if last != "" && last != r.User {
			flush()
		}
		last = r.User
		rows = append(rows, r)
	}
	if err := sc.Err(); err != nil {
		panic(err)
	}
	flush()
	fmt.Printf("период|%s|%s|users=%d|days=%d|hist3=%d|forecast_next=%d\n", first, today.AddDate(0, 0, -1).Format("2006-01-02"), users, days, eligible, received)
	keys := make([]string, 0, len(counts))
	for k := range counts {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool { return counts[keys[i]] > counts[keys[j]] })
	for _, k := range keys {
		fmt.Printf("сигнал|%s|%d|%d|%d\n", k, counts[k], daysCount[k], reached[k])
	}
	report("screen_min", screen)
	report("sleep_min", sleep)
	report("steps", steps)
	report("unlocks", unlocks)
}
