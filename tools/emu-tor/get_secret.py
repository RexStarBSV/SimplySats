import re,subprocess,sys; sys.path.insert(0,'.')
import socksprobe as sp
import os; D=os.environ.get('EMU_TOR_DIR','.')+'/'
A=["adb","-s","emulator-5554"]
pid=subprocess.run(A+["shell","pidof","io.github.rexstarbsv.simplysats"],capture_output=True,text=True).stdout.strip()
port=int(subprocess.run("adb -s emulator-5554 shell \"ss -tlnp | grep simply\" | awk '{print $4}' | cut -d: -f2",shell=True,capture_output=True,text=True).stdout.strip())
subprocess.run(A+["shell","am","dumpheap",pid,"/data/local/tmp/h.hprof"]); import time; time.sleep(8)
subprocess.run(A+["pull","/data/local/tmp/h.hprof",D+"h.hprof"],capture_output=True)
d=open(D+"h.hprof","rb").read()
c={m for m in re.findall(rb'(?<![0-9a-f])[0-9a-f]{32}(?![0-9a-f])',d)}|{m.replace(b'\x00',b'') for m in re.findall(rb'(?:[0-9a-f]\x00){32}',d)}
h=sp.fwd(port)
for k in c:
    s,ok,a=sp.hs(h,k,b"probe"); s.close()
    if ok: open(D+"secret.txt","w").write(k.decode()); print("secret ok, port",port); break
subprocess.run(A+["shell","rm","/data/local/tmp/h.hprof"]); import os; os.remove(D+"h.hprof")
