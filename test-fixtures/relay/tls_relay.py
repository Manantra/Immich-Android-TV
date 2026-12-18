"""Actual relay v4 + bootstrap on isolated, ephemeral loopback TLS.
Only local fixtures. Never run as an externally accessible service."""
import sys,ssl,threading,json
from relay import Relay, LocalHTTP
from bootstrap import BootstrapHandler

class TLSRelay(LocalHTTP):
    def __init__(self,cert,key):
        self.tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.tls.minimum_version=ssl.TLSVersion.TLSv1_2
        self.tls.load_cert_chain(cert,key)
        self.counts={}
        super().__init__(Relay())
        self.origin="https://127.0.0.1:"+str(self.server_port)
        self.RequestHandlerClass=AuditedHandler
    def get_request(self):
        raw,address=super().get_request()
        try:
            return self.tls.wrap_socket(raw,server_side=True),address
        except BaseException:
            raw.close()
            raise
class AuditedHandler(BootstrapHandler):
    def do_POST(self):
        # Record only known operation labels, never paths containing arbitrary data.
        names={"/v1/"+k:k for k in ("create","submit","poll","cancel","status","ack","receipt","receipt-status","close")}
        name=names.get(self.path,"other")
        self.server.counts[name]=self.server.counts.get(name,0)+1
        super().do_POST()
def main():
    server=TLSRelay(sys.argv[1],sys.argv[2])
    thread=threading.Thread(target=server.serve_forever,args=(.05,),daemon=True)
    thread.start()
    try:
        print(server.origin+"/",flush=True)
        sys.stdin.read()
    finally:
        server.shutdown();server.server_close();thread.join(3)
        print(json.dumps({"requests":server.counts,"remaining_sessions":len(server.relay.sessions),"stopped":not thread.is_alive()}),flush=True)
        if thread.is_alive():raise RuntimeError("Server did not stop")
if __name__=="__main__":main()
