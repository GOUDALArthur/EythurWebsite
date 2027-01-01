from pathlib import Path
import os, sys, shutil, socket, time, subprocess as sp, tempfile, secrets, json

here = Path(__file__).resolve().parent
repo = here.parents[1]
action = sys.argv[1]
opts = dict(a.split('=', 1) for a in sys.argv[2:])
slot = Path(tempfile.gettempdir()) / ('market11b-tests.lock' if action=='test' else 'market11b-session.lock')
if action == 'stop':
    if not slot.is_dir():
        sys.exit('No bench')
    (slot/'stop').touch()
    for _ in range(600):
        if not slot.exists():
            sys.exit(0)
        time.sleep(.2)
    sys.exit('Stop timeout')
if action in ('check','smoke','learning'):
    if not (slot/'root').is_file():
        sys.exit('Wait for the login URL in the start terminal')
    root = Path((slot/'root').read_text())
    env = json.loads((root/'session.json').read_text())
    sys.exit(sp.call([env['MARKET_NODE_BIN'], here/'check.mjs', action], env=env, cwd=root))

def find(base, pattern):
    item = next(base.glob(pattern), None)
    if not item:
        sys.exit(f'Missing {base}/{pattern}')
    return item.resolve()

home = Path(opts.get('gradle') or Path.home()/'.gradle').resolve()
gradle = find(home,'wrapper/dists/gradle-8.14.9-bin/*/gradle-*/bin/gradle.bat')
jar = find(home,'caches/modules-2/files-2.1/org.postgresql/postgresql/42.7.2/*/postgresql-42.7.2.jar')
if opts.get('pg'):
    pg = Path(opts['pg']).resolve()
else:
    candidates = list(slot.parent.glob('*/node_modules/@embedded-postgres/windows-x64/native/bin/postgres.exe'))
    if shutil.which('postgres'):
        candidates.insert(0,Path(shutil.which('postgres')))
    pg = next((f.parent for f in candidates if b' 17.' in sp.check_output([f,'--version'])),None)
    if not pg:
        sys.exit('PostgreSQL 17 required, specify -PgBin')
for exe in ('initdb.exe','postgres.exe','pg_ctl.exe'):
    find(pg,exe)
node = Path(opts['node'] or Path(shutil.which('node') or sys.exit('Node 24 missing')).parent).resolve()
pw = Path(opts['pw']).resolve() if opts.get('pw') else next((d/'node_modules/playwright-core' for d in (repo,repo/'frontend') if (d/'node_modules/playwright-core').exists()),None)
if not pw:
    pw = find(slot.parent,'*/node_modules/playwright-core')
find(pw,'package.json')
find(repo,'frontend/node_modules/.bin/vite.cmd')
env = {k:v for k,v in os.environ.items() if k.upper() in
       'SYSTEMROOT SYSTEMDRIVE WINDIR TEMP TMP USERPROFILE APPDATA LOCALAPPDATA HOMEDRIVE HOMEPATH PATH PATHEXT COMSPEC PROGRAMFILES PROGRAMFILES(X86) PROGRAMW6432 NUMBER_OF_PROCESSORS PROCESSOR_ARCHITECTURE OS'.split()}
env['PATH'] = str(node)+';'+env['PATH']
if not sp.check_output([node/'node.exe','-v'],env=env).startswith(b'v24.'):
    sys.exit('Use -NodeDir with Node 24')
for exe in ('java','javac','npm.cmd'):
    if not shutil.which(exe,path=env['PATH']):
        sys.exit(f'Missing {exe} (JDK 21, npm)')
port='55432' if action=='test' else '55434'
if not any((Path(env[key])/'Microsoft/Edge/Application/msedge.exe').exists()
           for key in ('PROGRAMFILES(X86)','PROGRAMFILES','LOCALAPPDATA') if key in env):
    sys.exit('Microsoft Edge required for the browser checks')
if b' 17.' not in sp.check_output([pg/'postgres.exe','--version'],env=env):
    sys.exit('Use PostgreSQL 17 with -PgBin')
find(home,'caches/8.14.9/generated-gradle-jars/gradle-api-8.14.9.jar')
find(node,'npm.cmd')
http_port = 18082 if opts.get("scope") == "12b" else 8080
ports = [int(port)] if action in ('test','stock','verify12') else [int(port),54321,http_port,5183,5184]
def active(port):
    with socket.socket() as sock:
        sock.settimeout(.2)
        return sock.connect_ex(('127.0.0.1',port)) == 0
for candidate in ports:
    with socket.socket() as sock:
        sock.setsockopt(socket.SOL_SOCKET,socket.SO_EXCLUSIVEADDRUSE,1)
        try:
            sock.bind(('127.0.0.1',candidate))
        except OSError:
            sys.exit(f'Port {candidate} unavailable on 127.0.0.1')
slot.mkdir()
root = Path(tempfile.mkdtemp(prefix='b11-'))
out = root.with_name(root.name+'-logs')
out.mkdir()
print('Logs',out)
data = root/'data'
front = root/'frontend'
back = root/'backend-root'
config = back/'site-backend/bench.conf'
origin = 'http://127.0.0.1:5183'
api = f'http://127.0.0.1:{http_port}'
db = 'jdbc:postgresql://127.0.0.1:55434/'
local = dict(LOCAL_DB_AUTH_URL=db+'bench_auth?ApplicationName=bench-auth',
             LOCAL_DB_INAZUMA_URL=db+'bench_tcg?ApplicationName=bench-pool',
             LOCAL_DB_INAZUMA_RELAY_URL=db+'bench_tcg?ApplicationName=bench-relay',
             LOCAL_DB_AUTH_USER='postgres',LOCAL_DB_INAZUMA_USER='postgres',
             LOCAL_DB_AUTH_PWD='unused',LOCAL_DB_INAZUMA_PWD='unused',
             LOCAL_JWT_SECRET=secrets.token_hex(40),CORS_ALLOWED_ORIGINS=origin,HOST='127.0.0.1',PORT=str(http_port))
env.update(local, VITE_BACKEND_URL=api,VITE_API_BASE_URL=api+'/api',
           VITE_SUPABASE_AUTH_URL='http://127.0.0.1:54321',VITE_SUPABASE_AUTH_ANON_KEY='synthetic',
           INAZUMA_TEST_PG_PORT='55432',MARKET_BROWSER_FRONTEND=str(front),
           PLAYWRIGHT_CORE_PATH=str(pw),MARKET_NODE_BIN=str(node/'node.exe'),
           MARKET_11B_OUT_DIR=str(out),MARKET_PROFILE_OUT_DIR=str(out/'profile'),
           MARKET_LOT10B_OUT_DIR=str(out/'lot10b'),GRADLE_USER_HOME=str(root/'gradle'),
           BENCH_DATA=str(data),PG_JAR=str(jar),NPM_CONFIG_UPDATE_NOTIFIER='false',NPM_CONFIG_OFFLINE='true',NPM_CONFIG_CACHE=str(root/'npm'))
children = []
results = []
def run(name, args, cwd=root, background=False, optional=False):
    print(name,flush=True)
    start = time.monotonic()
    with (out/(name+'.log')).open('wb') as log:
        proc = sp.Popen(args,cwd=cwd,env=env,stdout=log,stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
    children.append(proc)
    if background:
        return proc
    code = proc.wait()
    results.append([name,code,round((time.monotonic()-start)*1000)])
    (out/'results.json').write_text(json.dumps(results))
    if code and not optional:
        raise RuntimeError(f'{name} exit {code}, see {out}')

helper = ['java','-cp',str(root)+';'+str(jar),'PgE2eHelper']
def sql(name):
    run(name,helper+[name,port,'bench_auth','bench_tcg'])

def ready(port,proc):
    for _ in range(1800):
        if proc.poll() is not None or (slot/'stop').exists():
            break
        if active(port):
            return
        time.sleep(.2)
    raise RuntimeError(f'Service {port} unavailable, inspect {out}')

grad = [gradle,'--offline','--no-daemon','--no-build-cache','--console=plain','-Pkotlin.compiler.execution.strategy=in-process','-Dorg.gradle.jvmargs=-Xmx2g']
def tests():
    for key in local:
        env.pop(key,None)
    env['NODE_OPTIONS']='--require="'+(here/'pw-edge-shim.cjs').as_posix()+'"'
    extra = []
    if opts.get("scope") == "12b":
        init = root/'scope.gradle'
        # Historical scenarios deliberately invoking the initial market rollback are out of scope.
        init.write_text("""allprojects {
 tasks.withType(Test).configureEach {
    filter {
        excludeTestsMatching '*.MarketCoreTest.acquisitionGuard'
        ['installationsAndCleanRollback','balancesAndRollbackGuard','ownersAndPlacements','specializationAndDates',
         'setsAndCleanup','concurrentBackfill','privateObjectsAndIndependentRollbackGuards','atomicFailures'].each {
            excludeTestsMatching '*.MarketPostgresTest.' + it
        }
    }
 }
}""")
        extra = ['-I', init]
    jvm = run('jvm',grad+extra+[':site-backend:test',':inazuma-tcg:test',':site-backend:buildFatJar','--continue'],back,True)
    del env['NODE_OPTIONS']
    for f in sorted((front/'tests').glob('*.test.mjs')):
        run(f.stem,[node/'node.exe','--test','--test-reporter=tap',f],root if f.name=='realtime.test.mjs' else front,optional=True)
    run('npm-build',[node/'npm.cmd','run','build'],front,optional=True)
    run('vite-build',[front/'node_modules/.bin/vite.cmd','build'],front,optional=True)
    env['NODE_OPTIONS']='--require="'+(here/'pw-edge-shim.cjs').as_posix()+'"'
    for name in ['market.browser','auction.sim.browser','trade.sim.browser','realtime.sim.browser']:
        run(name,[node/'node.exe','tests/'+name+'.mjs'],front,optional=True)
    code = jvm.wait()
    for xml in back.glob('*/build/test-results/test/*.xml'):
        shutil.copy(xml,out)
    (out/'jvm.exit').write_text(str(code))
    jars = list((back/'site-backend/build/libs').glob('*-all.jar'))
    if len(jars)==1:
        import zipfile
        with zipfile.ZipFile(jars[0]) as z:
            for name in ('market.conf','profile.conf'):
                if not z.read(name):
                    raise RuntimeError(name)
        env.update(local)
        env.pop('LOCAL_DB_INAZUMA_RELAY_URL')
        env['DB_INAZUMA_RELAY_URL']='jdbc:postgresql://127.0.0.1:1/trap'
        try:
            negative = sp.run(['java','-jar',jars[0],'-config='+str(config)],cwd=back,env=env,
                              capture_output=True,timeout=30)
            ok = negative.returncode!=0 and b'LOCAL_DB_INAZUMA_RELAY_URL' in negative.stdout+negative.stderr
            (out/'negative.json').write_text(json.dumps(dict(exit=negative.returncode,missingRelay=ok,resources=['market.conf','profile.conf'])))
            if not ok:
                raise RuntimeError('Missing relay check failed')
        except sp.TimeoutExpired:
            raise RuntimeError('Unexpected server start')
    else:
        raise RuntimeError('Expected one fat JAR')
    if code or any(r[1] for r in results):
        sys.exit(1)

def main():
    shutil.copytree(repo/'backend-root',back,ignore=shutil.ignore_patterns('build','.gradle','.kotlin','.env*','application-local.conf','*.iml'))
    if action not in ('stock','verify12'):
        shutil.copytree(repo/'frontend',front,ignore=ignore)
    shutil.copytree(home/'caches/modules-2',root/'gradle/caches/modules-2',ignore=shutil.ignore_patterns('*.lock'))
    shutil.copytree(home/'caches/8.14.9/generated-gradle-jars',root/'gradle/caches/8.14.9/generated-gradle-jars',ignore=shutil.ignore_patterns('*.lock'))
    shutil.copy(back/'site-backend/application-local.conf.example',config)
    run('compile',['javac','-encoding','UTF-8','-d',root,here/'PgE2eHelper.java'])
    run('initdb',[pg/'initdb.exe','-D',data,'-U','postgres','-A','trust','--encoding=UTF8','--no-locale'])
    env['BENCH_ID']=str(int.from_bytes((data/'global/pg_control').read_bytes()[:8],'little'))
    (data/'pg_hba.conf').write_text('host all all 127.0.0.1/32 trust\n')
    server = run('postgres',[pg/'postgres.exe','-D',data,'-h','127.0.0.1','-p',port,'-c','cluster_name=inazuma_market_disposable','-N','120'],background=True)
    ready(int(port),server)
    time.sleep(.5)
    sql('setup')
    sql('verify')
    if action=='verify12': return
    if action=='stock':
        for key in local:
            env.pop(key,None)
        env['INAZUMA_TEST_PG_PORT']=port
        try:
            run('jvm',grad+[':inazuma-tcg:test','--tests','*TechniqueStockTest'],back)
        finally:
            for xml in back.glob('*/build/test-results/test/*.xml'):
                shutil.copy(xml,out)
        return
    if action=='failure':
        raise RuntimeError('Deliberate interruption')
    if action=='test':
        return tests()
    serve()

def serve():
    login = front/'src/modules/auth/views/Login.vue'
    login.write_text(''.join(line for line in login.read_text('utf8').splitlines(True) if 'https://' not in line),encoding='utf8')
    vite = front/'vite.config.ts'
    policy = f"default-src 'self'; connect-src 'self' ws://127.0.0.1:5183 {api} http://127.0.0.1:54321; img-src 'self' data: blob: {api}; style-src 'self' 'unsafe-inline'; font-src 'self' data:; form-action 'self'; object-src 'none'"
    vite.write_text(vite.read_text('utf8').replace('plugins: [vue()],',
        'plugins: [vue()], envDir:false, server:{headers:{"Content-Security-Policy":'+json.dumps(policy)+'}},'),encoding='utf8')
    auth = run('auth',[node/'node.exe',here/'auth.mjs'],background=True)
    ready(54321,auth)
    web = run('vite',[front/'node_modules/.bin/vite.cmd','--host','127.0.0.1','--port','5183','--strictPort'],front,True)
    ready(5183,web)
    print('Isolated Gradle home',env['GRADLE_USER_HOME'])
    print('cwd',back,'task :site-backend:run', '-config='+str(config))
    if action=='ide':
        (root/'ide.env').write_text('\n'.join(k+'='+v for k,v in local.items()))
        print('IDE environment',root/'ide.env')
    else:
        init = root/'run.gradle'
        # Historical scenarios deliberately invoking the initial market rollback are out of scope.
        init.write_text("""allprojects {
    tasks.withType(JavaExec).configureEach {
        if (path == ':site-backend:run') args '-config=' + System.getenv('BENCH_CONFIG')
    }
}""")
        env['BENCH_CONFIG']=str(config)
        ktor = run('ktor',grad+['-I',init,':site-backend:run'],back,True)
        ready(http_port,ktor)
    (root/'session.json').write_text(json.dumps({k:v for k,v in env.items() if k not in local}))
    (slot/'root').write_text(str(root))
    print(origin+'/login?redirect=/inazuma/market')
    while not (slot/'stop').exists():
        if any(c.poll() is not None for c in children if c.args[0]==pg/'postgres.exe' or c in (auth,web) or (action=='start' and c==ktor)):
            raise RuntimeError('Service exited')
        time.sleep(.25)

def ignore(path,names):
    skip = {'.vite','.vite-temp','.cache','.tmp'}
    if Path(path)==repo/'frontend':
        skip.add('dist')
    return skip | {n for n in names if n.startswith('.env') or n.endswith('.tsbuildinfo')}

try:
    main()
finally:
    for child in reversed(children):
        if child.poll() is None:
            if child.args[0]==pg/'postgres.exe' and (data/'postmaster.pid').exists() and (data/'postmaster.pid').read_text().splitlines()[0]==str(child.pid):
                sp.call([pg/'pg_ctl.exe','stop','-D',data,'-m','fast'],env=env)
            if child.poll() is None:
                sp.call(['taskkill','/T','/F','/PID',str(child.pid)],stdout=sp.DEVNULL)
            child.wait(timeout=10)
    for i in range(30):
        try:
            shutil.rmtree(root)
            break
        except OSError:
            time.sleep(.5)
    status = dict(remaining=[p for p in ports if active(p)],removed=not root.exists())
    print(status)
    shutil.rmtree(slot)
    (out/'cleanup.json').write_text(json.dumps(status))
    if status['remaining'] or not status['removed']:
        raise RuntimeError('Check cleanup status above')
