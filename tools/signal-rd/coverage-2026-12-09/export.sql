-- psql variables: cutoff (YYYY-MM-DD), dev_ids (comma-separated user IDs).
-- Output contains sensitive per-user device data: pipe directly to the analyser.
SELECT json_build_object(
  'u', md5(u.id), 'date', d.date, 'reg', (u.created_at AT TIME ZONE 'Europe/Moscow')::date,
  'sleep', d.sleep_min, 'bed', to_char(d.bedtime, 'HH24:MI'),
  'wake', to_char(d.wakeup, 'HH24:MI'), 'steps', d.steps,
  'screen', d.screen_min, 'unlocks', d.unlocks,
  'first', to_char(d.first_unlock, 'HH24:MI'), 'last', to_char(d.last_unlock, 'HH24:MI'),
  'apps', COALESCE(d.top_apps, '[]'::jsonb), 'battery', d.battery_morning,
  'hu', d.hourly_unlocks, 'hs', d.hourly_screen, 'ht', d.hourly_steps,
  'work', COALESCE(u.profile->>'work_apps', ''),
  'fetched', EXISTS (
    SELECT 1 FROM morning_messages m WHERE m.user_id = d.user_id
      AND m.date = d.date + 1 AND m.message <> '' AND m.sent_at IS NOT NULL
  )
)::text
FROM daily_data d JOIN users u ON u.id = d.user_id
WHERE NOT u.is_dev AND u.id NOT LIKE 'mock\_%' ESCAPE '\'
  AND NOT (u.id = ANY(string_to_array(:'dev_ids', ',')))
  AND d.date < :'cutoff'::date
ORDER BY md5(u.id), d.date;
