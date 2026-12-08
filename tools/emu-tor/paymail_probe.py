import sys,ssl,json,time,http.client,urllib.parse; sys.path.insert(0,'.')
import socksprobe as sp
from socks_probe_cases import H,SEC
def req(host,method,path,body=None,purpose=b"paymail:pm"):
    s,ok,a=sp.hs(H,SEC,purpose,timeout=60); r=sp.connect(s,host,443)
    if r[1]!=0: return "socks 0x%02x"%r[1],None
    w=ssl.create_default_context().wrap_socket(s,server_hostname=host); w.settimeout(60)
    hdr=f"{method} {path} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: probe\r\nAccept: application/json\r\nConnection: close\r\n"
    if body is not None: hdr+=f"Content-Type: application/json\r\nContent-Length: {len(body)}\r\n"
    w.sendall(hdr.encode()+b"\r\n"+(body or b"")); b=b""
    while True:
        c=w.recv(65536)
        if not c: break
        b+=c
    head,_,rest=b.partition(b"\r\n\r\n"); st=head.split(b"\r\n")[0].decode()
    if b"chunked" in head.lower():
        out=b""
        while rest:
            n,_,rest=rest.partition(b"\r\n"); 
            try: k=int(n,16)
            except: break
            if k==0: break
            out+=rest[:k]; rest=rest[k+2:]
        rest=out
    return st,rest
for dom,disc in [("simply.cash","simply.cash"),("relayx.io","relayx.io"),("twetch.com","twetch.com"),("handcash.io","cloud.handcash.io")]:
    t=time.time(); st,body=req(disc,"GET","/.well-known/bsvalias")
    line=f"{dom:12s} discovery@{disc}: {st}"
    try:
        caps=json.loads(body)["capabilities"]; dest=caps.get("paymentDestination") or caps.get("759684b1a19a")
        line+=f"; paymentDestination={'yes' if dest else 'no'}; p2p={'yes' if caps.get('2a40af698840') else 'no'}"
        if dest:
            u=urllib.parse.urlparse(dest.replace("{alias}","nobody-0123456").replace("{domain.tld}",dom))
            st2,b2=req(u.hostname,"POST",u.path,json.dumps({"senderName":"probe","senderHandle":"probe@invalid.example","dt":"2026-12-06T00:00:00Z","amount":10000,"purpose":"test"}).encode())
            line+=f"; made-up alias destination: {st2} {(b2 or b'')[:90]!r}"
    except Exception as e: line+=f"; parse: {type(e).__name__}"
    print(line+f" t={time.time()-t:.1f}s",flush=True)
