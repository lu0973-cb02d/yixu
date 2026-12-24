"""A stand-in for an AI model, for the long check: model.py <port> <key> <file> <certificate> <its key>. It takes the first move offered and says
so; without the right key, or while the file is there, it refuses. Prints what it was asked."""
import json, os, ssl, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
PORT, KEY, BROKEN = int(sys.argv[1]), sys.argv[2], sys.argv[3]


class Model(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get('Content-Length', 0))) or '{}')
        question = body.get('messages', [{}])[-1].get('content', '')
        fine = self.path == '/v1/chat/completions' and self.headers.get('Authorization') == 'Bearer ' + KEY and not os.path.exists(BROKEN)
        print(self.path, body.get('model'), len(question), 'characters,', 'answered' if fine else 'refused', flush=True)
        content = json.dumps({'choice': 2 if '请选择 2' in question else 1, 'say': '我是测试模型'}, ensure_ascii=False)
        answer = json.dumps({'choices': [{'message': {'role': 'assistant', 'content': content}}]} if fine else {'error': 'no'}).encode()
        self.send_response(200 if fine else 500)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)

    def log_message(self, *_):
        pass


server = ThreadingHTTPServer(('127.0.0.1', PORT), Model)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
tls.load_cert_chain(sys.argv[4], sys.argv[5])
server.socket = tls.wrap_socket(server.socket, server_side=True)
server.serve_forever()
