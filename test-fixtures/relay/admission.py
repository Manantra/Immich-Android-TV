"""In-process admission-control prototype. No public registration endpoint."""
import ipaddress
import threading
import time
from collections import deque

def peer_prefix(peer):
    """Only call with the trusted transport peer, never a request-supplied header."""
    if not isinstance(peer,str) or len(peer)>64 or "%" in peer:
        raise ValueError("Invalid peer")
    ip=ipaddress.ip_address(peer)
    if isinstance(ip,ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip=ip.ipv4_mapped
    if isinstance(ip,ipaddress.IPv4Address):
        return str(ip)+"/32"
    return str(ipaddress.ip_network((ip,64),strict=False))

class Admission:
    """Bounded sliding-window counters. Reject instead of evicting active peers."""
    def __init__(self, *, total, per_peer, peers=128, window=60, clock=time.monotonic):
        if not (1<=per_peer<=total<=2400 and 1<=peers<=128 and 1<=window<=120):
            raise ValueError("Invalid admission limits")
        self.total,self.per_peer,self.peers,self.window=total,per_peer,peers,window
        self.clock=clock
        self.global_events=deque()
        self.by_peer={}
        self.lock=threading.Lock()

    def prune_locked(self,now):
        cutoff=now-self.window
        while self.global_events and self.global_events[0]<=cutoff:
            self.global_events.popleft()
        for key in list(self.by_peer):
            q=self.by_peer[key]
            while q and q[0]<=cutoff:
                q.popleft()
            if not q:
                del self.by_peer[key]

    def purge(self):
        with self.lock:
            self.prune_locked(self.clock())

    def allow(self,peer):
        try:key=peer_prefix(peer)
        except ValueError:return False
        with self.lock:
            now=self.clock()
            self.prune_locked(now)
            if len(self.global_events)>=self.total:
                return False
            q=self.by_peer.get(key)
            if q is None:
                if len(self.by_peer)>=self.peers:
                    return False
                q=self.by_peer[key]=deque()
            if len(q)>=self.per_peer:
                return False
            q.append(now);self.global_events.append(now)
            return True
