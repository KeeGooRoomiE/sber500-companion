#!/usr/bin/env python3
"""Refresh the aggregate-only snapshot used by web/user-behaviour/.

Reads PostgreSQL on the configured companion SSH host in a read-only session.
No individual user records, tokens, or chat messages are exported.
"""
import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
SQL = ROOT / 'backend/internal/api/user_behaviour.sql'
DEST = ROOT / 'web/user-behaviour/data.json'
REMOTE = ('set -a; . /opt/companion/.env; set +a; '
          'PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=120000" '
          'psql "$DATABASE_URL" -X -q -t -A -v ON_ERROR_STOP=1 '
          '-v dev="$DEV_USER_IDS" -v tz="${APP_TZ:-Europe/Moscow}"')

sql = ('PREPARE behaviour(text[],text) AS\n' + SQL.read_text() +
       "\nEXECUTE behaviour(string_to_array(:'dev', ','), :'tz');\n")
result = subprocess.run(['ssh', '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10',
                         'companion', REMOTE], input=sql, text=True,
                        stdout=subprocess.PIPE, check=True)
data = json.loads(result.stdout)
assert len(data['daily']) == 28 and data['timezone']
assert all(not isinstance(row, dict) or 'user_id' not in row for group in
           ('daily', 'heatmap', 'cohorts', 'chat_depth') for row in data[group])
DEST.parent.mkdir(parents=True, exist_ok=True)
fd, tmp = tempfile.mkstemp(dir=DEST.parent, prefix='.snapshot-')
with os.fdopen(fd, 'w') as f:
    json.dump(data, f, ensure_ascii=False, separators=(',', ':'))
    f.write('\n')
os.replace(tmp, DEST)
print('Срез обновлён; последний полный день:', data['last_complete_day'])
