"""Comparer le dossier de travail avec les 53 fichiers de référence du 10D, sans modifier Git."""
from pathlib import Path
from collections import Counter
import csv, hashlib, subprocess, sys
def sha(data):
    return hashlib.sha256(data).hexdigest()
def git(*args):
    return subprocess.check_output(['git', '--no-optional-locks', '-c', 'core.fsmonitor=false', *args],cwd=root)
if len(sys.argv)!=2:
    raise SystemExit('Utilisation : python comparer-10d.py <racine du dépôt>')
root=Path(sys.argv[1]).resolve(strict=True)
ref=Path(__file__).with_name('reference-10d.csv')
with ref.open(encoding='utf-8-sig',newline='') as f:
    rows=list(csv.DictReader(f,delimiter=';'))
if len(rows)!=53 or len({row['chemin'] for row in rows})!=53:
    raise SystemExit('Référence incomplète')
if Path(git('rev-parse','--show-toplevel').decode('utf-8').strip()).resolve()!=root:
    raise SystemExit('Indiquer la racine du dépôt')
rev=git('rev-parse','HEAD').decode().strip()
tracked=set(git('ls-files','-z').decode('utf-8',errors='replace').split('\0'))
present=set(git('ls-tree','-r','--name-only','-z',rev).decode('utf-8',errors='replace').split('\0'))
totals=Counter()
w=csv.writer(sys.stdout,delimiter=';',lineterminator='\n')
w.writerow(['chemin','etat_10d','revision','dans_index','dans_head','comparaison_travail','sha256_travail'])
for row in rows:
    path=row['chemin']
    if not path.startswith(('backend-root/','frontend/src/')) or '..' in Path(path).parts:
        raise SystemExit('Chemin de référence inattendu')
    p=root/path
    digest=''
    if p.is_symlink() or root not in p.resolve().parents:
        state='hors_controle'
    elif not p.is_file():
        state='absent'
    else:
        data=p.read_bytes()
        digest=sha(data)
        state='identique' if digest==row['sha256'] else ('fins_de_ligne' if sha(data.replace(b'\r\n',b'\n'))==row['sha256_lf'] else 'different')
    totals[state]+=1
    w.writerow([path,row['etat_10d'],rev,int(path in tracked),int(path in present),state,digest])
print(dict(totals),file=sys.stderr)
sys.exit(int(any(totals[k] for k in ('absent','hors_controle','different'))))
