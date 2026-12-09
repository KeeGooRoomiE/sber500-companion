#!/usr/bin/env python3
"""Local-only preview: serve web/ and proxy the behaviour API to a read-only SSH query."""
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import subprocess
import threading
import time

ROOT = Path(__file__).resolve().parents[2]
SQL = ROOT / 'backend/internal/api/user_behaviour.sql'
REMOTE = ('set -a; . /opt/companion/.env; set +a; '
          'PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=120000" '
          'psql "$DATABASE_URL" -X -q -t -A -v ON_ERROR_STOP=1 '
          '-v dev="$DEV_USER_IDS" -v tz="${APP_TZ:-Europe/Moscow}"')
lock = threading.Lock()
cached = None
cached_at = 0.0


class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ROOT / 'web'), **kwargs)

    def do_GET(self):
        if self.path != '/api/v1/user-behaviour':
            return super().do_GET()
        global cached, cached_at
        try:
            with lock:
                if cached is None or time.monotonic() - cached_at >= 1200:
                    sql = ('PREPARE behaviour(text[],text) AS\n' + SQL.read_text() +
                           "\nEXECUTE behaviour(string_to_array(:'dev', ','), :'tz');\n")
                    result = subprocess.run(['ssh', '-o', 'BatchMode=yes', '-o',
                                             'ConnectTimeout=10', 'companion', REMOTE],
                                            input=sql, text=True, stdout=subprocess.PIPE,
                                            check=True, timeout=130)
                    value = json.loads(result.stdout)
                    cached = json.dumps(value, ensure_ascii=False).encode()
                    cached_at = time.monotonic()
                body = cached
            self.send_response(200)
            self.send_header('Content-Type', 'application/json; charset=utf-8')
            self.send_header('Cache-Control', 'no-store')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (OSError, ValueError, subprocess.SubprocessError):
            self.send_error(503, 'Агрегаты временно недоступны')


if __name__ == '__main__':
    print('Локальная страница: http://127.0.0.1:8766/user-behaviour/', flush=True)
    ThreadingHTTPServer(('127.0.0.1', 8766), Handler).serve_forever()
