-- Aggregate-only snapshot for the local user-behaviour page. No user identifiers or text leave the database.
WITH bounds AS (
  SELECT (now() AT TIME ZONE $2)::date AS today
), users_real AS MATERIALIZED (
  SELECT id FROM users WHERE NOT is_dev AND id NOT LIKE 'mock\_%' ESCAPE '\'
    AND NOT (id = ANY($1))
), days AS (
  SELECT d::date AS day FROM bounds, generate_series(today - 28, today - 1, interval '1 day') d
), events AS MATERIALIZED (
  SELECT l.user_id, (l.ts AT TIME ZONE $2)::date AS day,
    extract(hour FROM l.ts AT TIME ZONE $2)::int AS hour,
    l.component, l.trigger, l.result
  FROM call_log l JOIN users_real u ON u.id = l.user_id CROSS JOIN bounds b
  WHERE l.ts >= ((b.today - 28)::timestamp AT TIME ZONE $2)
    AND l.ts < ((b.today + 1)::timestamp AT TIME ZONE $2)
    AND ((l.call_type = 'llm' AND l.trigger IN ('user_action','followup'))
      OR l.component IN ('checkin','morning_api','notification_opened'))
), mechanics AS MATERIALIZED (
  SELECT user_id,day,hour,CASE
    WHEN component = 'morning_api' AND result = 'ok' THEN 'morning'
    WHEN component = 'checkin' AND result = 'ok' THEN 'checkin'
    WHEN component = 'llm_day_review' AND result = 'ok' THEN 'review'
    WHEN component = 'llm_weekly' AND result = 'ok' THEN 'weekly'
    WHEN component = 'llm_insight' AND result = 'ok' THEN 'insight'
    WHEN component = 'llm_explore' AND result = 'ok' THEN 'explore'
    WHEN component = 'llm_followup' AND result = 'ok' THEN 'followup'
    WHEN component = 'llm_chat' AND result = 'ok' THEN 'chat'
    ELSE NULL END AS mechanic
  FROM events
), daily AS (
  SELECT d.day,
    (SELECT count(*) FROM user_activity a JOIN users_real u ON u.id=a.user_id WHERE a.date=d.day) AS dau,
    coalesce(jsonb_object_agg(m.mechanic, m.users) FILTER (WHERE m.mechanic IS NOT NULL),'{}'::jsonb) AS mechanics
  FROM days d LEFT JOIN LATERAL (
    SELECT mechanic,count(DISTINCT user_id) users FROM mechanics
    WHERE day=d.day AND mechanic IS NOT NULL GROUP BY mechanic
  ) m ON true GROUP BY d.day
), heat_base AS (
  SELECT DISTINCT user_id,day,hour FROM events CROSS JOIN bounds b
  WHERE day < b.today AND (component IN ('checkin','notification_opened') OR (component LIKE 'llm_%' AND result='ok'))
), heat AS (
  SELECT extract(isodow FROM day)::int weekday,hour,count(*) AS user_days FROM heat_base GROUP BY 1,2
), cohort_base AS (
  SELECT (date_trunc('week',u.created_at AT TIME ZONE $2))::date AS week,u.id,
    (u.created_at AT TIME ZONE $2)::date AS reg
  FROM users u JOIN users_real r ON r.id=u.id CROSS JOIN bounds b
  WHERE (u.created_at AT TIME ZONE $2)::date BETWEEN b.today-84 AND b.today-1
), cohorts AS (
 SELECT c.week,count(*) AS users,
   count(*) FILTER(WHERE c.reg+1 < b.today) AS d1_base,
   count(*) FILTER(WHERE c.reg+1 < b.today AND EXISTS(SELECT 1 FROM user_activity a WHERE a.user_id=c.id AND a.date=c.reg+1)) AS d1,
   count(*) FILTER(WHERE c.reg+7 < b.today) AS d7_base,
   count(*) FILTER(WHERE c.reg+7 < b.today AND EXISTS(SELECT 1 FROM user_activity a WHERE a.user_id=c.id AND a.date=c.reg+7)) AS d7,
   count(*) FILTER(WHERE c.reg+14 < b.today) AS d14_base,
   count(*) FILTER(WHERE c.reg+14 < b.today AND EXISTS(SELECT 1 FROM user_activity a WHERE a.user_id=c.id AND a.date=c.reg+14)) AS d14
 FROM cohort_base c CROSS JOIN bounds b GROUP BY c.week ORDER BY c.week DESC LIMIT 10
), chat_users AS (
  SELECT m.user_id,count(*) AS messages,count(DISTINCT day) AS active_days
  FROM mechanics m CROSS JOIN bounds b WHERE m.mechanic='chat' AND m.day >= b.today-7 AND m.day < b.today GROUP BY m.user_id
), chat_depth AS (
  SELECT CASE WHEN messages=1 THEN '1' WHEN messages BETWEEN 2 AND 3 THEN '2–3' WHEN messages BETWEEN 4 AND 9 THEN '4–9' ELSE '10+' END AS bucket,
    count(*) AS users FROM chat_users GROUP BY 1
)
SELECT json_build_object(
  'generated_at',now(),'timezone',$2,'last_complete_day',(SELECT today-1 FROM bounds),
  'today',(SELECT json_build_object('day',b.today,
      'dau',(SELECT count(*) FROM user_activity a JOIN users_real u ON u.id=a.user_id WHERE a.date=b.today),
      'mechanics',coalesce((SELECT jsonb_object_agg(t.mechanic,t.users) FROM
        (SELECT mechanic,count(DISTINCT user_id) users FROM mechanics WHERE day=b.today AND mechanic IS NOT NULL GROUP BY mechanic) t),'{}'::jsonb)) FROM bounds b),
  'daily',coalesce((SELECT json_agg(daily ORDER BY day) FROM daily),'[]'::json),
  'heatmap',coalesce((SELECT json_agg(heat ORDER BY weekday,hour) FROM heat),'[]'::json),
  'cohorts',coalesce((SELECT json_agg(cohorts ORDER BY week DESC) FROM cohorts),'[]'::json),
  'chat_depth',coalesce((SELECT json_agg(chat_depth ORDER BY bucket) FROM chat_depth),'[]'::json)
);
