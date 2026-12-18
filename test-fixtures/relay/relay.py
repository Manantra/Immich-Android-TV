"""Loopback-only opaque relay experiment. Not a deployment service."""
import hashlib
import hmac
import re
import secrets
import threading
import time
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, HTTPServer
from admission import Admission

ID = re.compile(r"[0-9a-f]{32}", re.ASCII)
TOKEN = re.compile(r"[0-9a-f]{64}", re.ASCII)
POINT = re.compile(r"04[0-9a-f]{128}", re.ASCII)
HEX = re.compile(r"[0-9a-f]+", re.ASCII)

def digest(token):
    return hashlib.sha256(token.encode("ascii")).digest()

class Rejected(Exception):
    def __init__(self, status):
        self.status = status

@dataclass(repr=False)
class Session:
    phone: bytes
    tv: bytes
    deadline: float
    envelope: str = ""
    cancel: str = ""
    ack: str = ""
    delivered_hash: str = ""
    receipt: str = ""
    phone_budget: int = 64
    tv_budget: int = 256

class Relay:
    """Fixed lifetime, bounded state; no root, key, credential or account fields."""
    def __init__(self, clock=time.monotonic, capacity=32, ttl=120):
        if not (1 <= capacity <= 32 and 1 <= ttl <= 120):
            raise ValueError("Invalid limits")
        self.clock, self.capacity, self.ttl = clock, capacity, ttl
        self.lock = threading.RLock()
        self.sessions = {}
        # Experimental, deliberately conservative limits; not production tuning.
        self.creation_gate = Admission(total=8, per_peer=2, clock=clock)
        self.request_gate = Admission(total=1200, per_peer=300, clock=clock)

    def create_from_peer(self, sid, peer):
        # Admission prototype only. No HTTP creation route.
        # Charge before validating or attempting allocation.
        if not self.creation_gate.allow(peer):
            raise Rejected(429)
        return self.create(sid)


    def purge(self):
        with self.lock:
            now = self.clock()
            for sid in list(self.sessions):
                if now >= self.sessions[sid].deadline:
                    del self.sessions[sid]

    def create(self, sid):
        # Trusted local fixture control plane ONLY. Not exposed as HTTP.
        if not isinstance(sid, str) or not ID.fullmatch(sid):
            raise Rejected(400)
        with self.lock:
            self.purge()
            if sid in self.sessions:
                raise Rejected(409)
            if len(self.sessions) >= self.capacity:
                raise Rejected(429)
            phone, tv = secrets.token_hex(32), secrets.token_hex(32)
            self.sessions[sid] = Session(digest(phone), digest(tv), self.clock()+self.ttl)
            return phone, tv

    @staticmethod
    def validate(kind, sid, body):
        if not isinstance(body, str) or len(body) > 4302:
            raise Rejected(400)
        if kind in {"poll", "status", "receipt-status", "close"}:
            if body:
                raise Rejected(400)
            return
        if kind == "submit":
            if not body.startswith("E:"):
                raise Rejected(400)
            body = body[2:]
        fields = body.split(".", 4)
        if kind == "receipt":
            if (len(fields)!=5 or fields[:2]!=["IMTV2R",sid] or
                not TOKEN.fullmatch(fields[2]) or fields[3] not in {"COMMITTED","REJECTED","STORAGE_FAILED","CANCELLED"} or
                not TOKEN.fullmatch(fields[4])):
                raise Rejected(400)
            return
        if kind == "submit":
            if len(fields) != 4 or fields[:2] != ["IMTV2", sid]:
                raise Rejected(400)
            point, cipher = fields[2:]
            if not POINT.fullmatch(point) or not 34 <= len(cipher) <= 4130 or len(cipher)%2 or not HEX.fullmatch(cipher):
                raise Rejected(400)
        else:
            version = {"cancel":"IMTV2C","ack":"IMTV2A"}[kind]
            if len(fields) != 3 or fields[:2] != [version,sid] or not TOKEN.fullmatch(fields[2]):
                raise Rejected(400)

    def act(self, kind, sid, token, body=""):
        roles = {"submit":"phone","cancel":"phone","status":"phone",
                 "poll":"tv","ack":"tv","close":"tv","receipt":"tv","receipt-status":"phone"}
        role = roles.get(kind)
        if role is None:
            raise Rejected(404)
        if not isinstance(sid,str) or not ID.fullmatch(sid) or not isinstance(token,str) or not TOKEN.fullmatch(token):
            raise Rejected(404)
        with self.lock:
            self.purge()
            item = self.sessions.get(sid)
            # Same status for missing/expired session, invalid token and wrong role.
            if item is None or not hmac.compare_digest(digest(token), getattr(item,role)):
                raise Rejected(404)
            # Valid TV cleanup must remain available when its polling budget is exhausted.
            # HTTP ingress quota still applies; automatic expiry is the fallback.
            if kind == "close":
                self.validate(kind,sid,body)
                del self.sessions[sid]
                return 204,""
            budget = role+"_budget"
            if getattr(item,budget) <= 0:
                raise Rejected(429)
            setattr(item,budget,getattr(item,budget)-1)
            self.validate(kind,sid,body)
            if kind == "submit":
                if item.cancel or item.ack or item.receipt:
                    raise Rejected(409)
                if item.envelope:
                    if hmac.compare_digest(item.envelope,body):
                        return 202,""
                    raise Rejected(409)
                item.envelope = body
                return 202,""
            if kind == "cancel":
                if item.receipt: raise Rejected(409)
                if item.cancel and not hmac.compare_digest(item.cancel,body):
                    raise Rejected(409)
                if not item.cancel:
                    item.cancel = body
                    item.envelope = ""
                return 202,""
            if kind == "poll":
                if item.ack or item.receipt:
                    return 204,""
                data = item.cancel or item.envelope
                if data and not item.cancel:
                    item.delivered_hash = hashlib.sha256(data[2:].encode("ascii")).hexdigest()
                return (200,data) if data else (204,"")
            if kind == "receipt":
                fields=body.split(".")
                if not item.delivered_hash or not hmac.compare_digest(fields[2],item.delivered_hash):
                    raise Rejected(409)
                if item.ack and fields[3]!="CANCELLED":
                    raise Rejected(409)
                if item.receipt and not hmac.compare_digest(item.receipt,body):
                    raise Rejected(409)
                item.receipt=body
                item.envelope=""
                return 202,""
            if kind == "receipt-status":
                return (200,item.receipt) if item.receipt else (204,"")
            if kind == "ack":
                if item.receipt and item.receipt.split(".")[3]!="CANCELLED":
                    raise Rejected(409)
                if not item.cancel:
                    raise Rejected(409)
                if item.ack and not hmac.compare_digest(item.ack,body):
                    raise Rejected(409)
                item.ack = body
                return 202,""
            # Relay does not assert authenticity; phone must verify opaque ack.
            return (200,item.ack) if item.ack else (204,"")

class LocalHTTP(HTTPServer):
    allow_reuse_address = False
    timeout = .2

    def __init__(self, relay):
        self.relay = relay
        super().__init__(("127.0.0.1",0), Handler)
        self.origin = "http://127.0.0.1:"+str(self.server_port)

    def service_actions(self):
        self.relay.purge()
        self.relay.creation_gate.purge()
        self.relay.request_gate.purge()

    def get_request(self):
        sock, address = super().get_request()
        sock.settimeout(1.0)
        return sock,address

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"
    server_version = "LocalFixture"
    sys_version = ""

    def log_message(self,*args):
        pass

    def reply(self,status,body=""):
        data = body.encode("ascii")
        self.send_response(status)
        self.send_header("Content-Type","text/plain; charset=us-ascii")
        self.send_header("Content-Length",str(len(data)))
        self.send_header("Cache-Control","no-store")
        self.send_header("X-Content-Type-Options","nosniff")
        self.send_header("Referrer-Policy","no-referrer")
        self.send_header("Connection","close")
        self.end_headers()
        if data:
            self.wfile.write(data)

    def send_error(self,code,message=None,explain=None):
        self.reply(code)

    def do_GET(self):
        self.reply(405)

    def do_OPTIONS(self):
        self.reply(405)

    def do_POST(self):
        try:
            # Transport peer only. Ignore X-Forwarded-For and similar input.
            if not self.server.relay.request_gate.allow(self.client_address[0]):
                raise Rejected(429)
            routes = {"/v1/"+k:k for k in ("submit","cancel","status","poll","ack","close","receipt","receipt-status")}
            if self.path not in routes:
                raise Rejected(404)
            # No CORS, cookies, URL credentials, redirects or chunked requests.
            if self.headers.get("Transfer-Encoding") is not None:
                raise Rejected(400)
            origins = self.headers.get_all("Origin",[])
            if origins and origins != [self.server.origin]:
                raise Rejected(403)
            if self.headers.get_all("Host",[]) != ["127.0.0.1:"+str(self.server.server_port)]:
                raise Rejected(403)
            lengths = self.headers.get_all("Content-Length",[])
            if len(lengths)!=1 or not re.fullmatch(r"[0-9]{1,4}",lengths[0]):
                raise Rejected(400)
            size = int(lengths[0])
            if size > 4302:
                raise Rejected(413)
            if self.headers.get_all("Content-Type",[]) != ["text/plain"]:
                raise Rejected(415)
            auth = self.headers.get_all("Authorization",[])
            sid = self.headers.get_all("X-Pairing-Session",[])
            if len(auth)!=1 or not auth[0].startswith("Bearer ") or len(sid)!=1:
                raise Rejected(404)
            body = self.rfile.read(size)
            if len(body)!=size:
                raise Rejected(400)
            try:
                payload=body.decode("ascii")
            except UnicodeDecodeError:
                raise Rejected(400)
            status,out=self.server.relay.act(routes[self.path],sid[0],auth[0][7:],payload)
            self.reply(status,out)
        except Rejected as e:
            self.reply(e.status)
        except (TimeoutError,ConnectionError):
            self.close_connection=True
