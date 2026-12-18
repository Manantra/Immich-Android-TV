"""Loopback-only registration experiment, never a production endpoint."""
import re
from relay import Handler, Rejected, ID

class BootstrapHandler(Handler):
    def do_POST(self):
        if self.path != "/v1/create":
            return super().do_POST()
        try:
            if not self.server.relay.request_gate.allow(self.client_address[0]):
                raise Rejected(429)
            # Native fixture client only; Origin absence is NOT authentication.
            if self.headers.get_all("Host",[]) != ["127.0.0.1:"+str(self.server.server_port)]:
                raise Rejected(403)
            if any(self.headers.get_all(k,[]) for k in ("Origin","Cookie","Authorization","X-Pairing-Session","Transfer-Encoding")):
                raise Rejected(403)
            if self.headers.get_all("Content-Type",[]) != ["text/plain"]:
                raise Rejected(415)
            if self.headers.get_all("Content-Length",[]) != ["39"]:
                raise Rejected(400)
            body=self.rfile.read(39)
            try:value=body.decode("ascii")
            except UnicodeDecodeError:raise Rejected(400)
            if not re.fullmatch(r"IMTV2B\.[0-9a-f]{32}",value):
                raise Rejected(400)
            sid=value[7:]
            # Creation gate charges attempts, including duplicates.
            phone,tv=self.server.relay.create_from_peer(sid,self.client_address[0])
            self.reply(201,"IMTV2T."+sid+"."+phone+"."+tv)
        except Rejected as e:self.reply(e.status)
        except (TimeoutError,ConnectionError):self.close_connection=True
