import sys,subprocess,socket,ssl,time,json; sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
import socksprobe as sp
port=int(subprocess.run("adb -s emulator-5554 shell \"ss -tlnp | grep simply\" | awk '{print $4}' | cut -d: -f2",shell=True,capture_output=True,text=True).stdout.strip())
H=sp.fwd(port); SEC=open('secret.txt').read().strip().encode()
def tryc(host,p,purpose=b"paymail:probe",tls=False,get=None,to=60):
    t=time.time()
    try:
        s,ok,a=sp.hs(H,SEC,purpose,timeout=to)
        if not ok: return f"auth={a!r}"
        r=sp.connect(s,host,p); code=r[1] if len(r)>1 else None
        out=f"rep=0x{code:02x}" if code is not None else f"rep=none({r!r})"
        if code==0 and tls:
            ctx=ssl.create_default_context(); w=ctx.wrap_socket(s,server_hostname=host); w.settimeout(to)
            w.sendall(f"GET {get} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: probe\r\nAccept: application/json\r\nConnection: close\r\n\r\n".encode())
            b=b""
            while len(b)<4096:
                c=w.recv(4096)
                if not c: break
                b+=c
            out+=" "+b.split(b"\r\n")[0].decode(errors="replace")+" "+str(len(b))+"B"
            w.close()
        elif code==0 and get:
            s.sendall(f"GET {get} HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\n\r\n".encode()); s.settimeout(to); b=s.recv(4096)
            out+=" "+b.split(b"\r\n")[0].decode(errors="replace")
        s.close(); return out+f" t={time.time()-t:.1f}s"
    except Exception as e: return f"EXC {type(e).__name__} {e} t={time.time()-t:.1f}s"
if __name__=="__main__":
    cases=[
     ("clearnet simply.cash discovery","simply.cash",443,dict(tls=True,get="/.well-known/bsvalias")),
     ("clearnet relayx.io discovery","relayx.io",443,dict(tls=True,get="/.well-known/bsvalias")),
     ("clearnet twetch.com discovery","twetch.com",443,dict(tls=True,get="/.well-known/bsvalias")),
     ("clearnet handcash.io discovery","handcash.io",443,dict(tls=True,get="/.well-known/bsvalias")),
     ("clearnet cloud.handcash.io discovery","cloud.handcash.io",443,dict(tls=True,get="/.well-known/bsvalias")),
     ("onion Tor Project plain http","2gzyxa5ihm7nsggfxnu52rck2vv4rvmdlkiu3zzui5du4xyclen53wid.onion",80,dict(get="/")),
     ("nonexistent name .invalid","nonexistent-host-0123.invalid",443,{}),
     ("nonexistent domain","no-such-host-0123456789.example.com",443,{}),
     ("loopback target 127.0.0.1:1 (exit policy)","127.0.0.1",1,{}),
     ("refused port on real host","example.com",81,dict(to=90)),
     ("onion v3 not published","a"*56+".onion",80,dict(to=120)),
     ("onion invalid (bad checksum)","abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion",80,{}),
     ("onion too short","abc.onion",80,{}),
     ("empty isolation purpose",  "example.com",443,dict(purpose=b"")),
     ("purpose with empty identity","example.com",443,dict(purpose=b"paymail:")),
    ]
    for n,h,p,k in cases:
        print(f"{n:48s} {tryc(h,p,**k)}",flush=True)
