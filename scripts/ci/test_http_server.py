#!/usr/bin/env python3
"""HTTP-сервер для e2e-тестов (127.0.0.1:8000).

/      -> маркер "nexo-e2e-ok": тестовый Xray-сервер перенаправляет сюда запросы к 198.18.0.1,
          поэтому получить маркер можно только через прокси.
/sub   -> подписка (base64 ссылок) с заголовками, как у панелей: profile-title,
          subscription-userinfo, profile-update-interval.
"""
import base64
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LINKS_FILE = sys.argv[1]
GIB = 1024 ** 3


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/sub"):
            with open(LINKS_FILE, "rb") as f:
                body = base64.b64encode(f.read())
            expire = int(time.time()) + 30 * 86400
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("profile-title", "base64:" + base64.b64encode("Nexo E2E".encode()).decode())
            self.send_header("subscription-userinfo",
                             f"upload={GIB}; download={2 * GIB}; total={10 * GIB}; expire={expire}")
            self.send_header("profile-update-interval", "12")
            self.send_header("profile-web-page-url", "https://example.com/sub-info")
            self.send_header("profile-shop-page-url", "https://example.com/renew")
        else:
            body = b"nexo-e2e-ok\n"
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        sys.stderr.write("http: " + (fmt % args) + "\n")


ThreadingHTTPServer(("127.0.0.1", 8000), Handler).serve_forever()
