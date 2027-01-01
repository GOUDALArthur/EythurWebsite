"""Lecture seule, comparaison des fichiers du complément profil avant le 11B."""
from collections import Counter
import csv
import hashlib
from pathlib import Path
import re
import sys

def main():
    if len(sys.argv) != 2:
        raise SystemExit('Utilisation : python verifier-11a.py <racine du dépôt>')
    root = Path(sys.argv[1]).resolve(strict=True)
    with Path(__file__).with_name('reference-11a.csv').open(encoding='utf-8-sig',newline='') as fp:
        rows = list(csv.DictReader(fp,delimiter=';'))
    if len(rows) != 29 or len({r['chemin'] for r in rows}) != 29:
        raise SystemExit('Référence incomplète')
    counts = Counter()
    out = csv.writer(sys.stdout,delimiter=';',lineterminator='\n')
    out.writerow(['chemin','etat_git_11a','comparaison'])
    for row in rows:
        rel = row['chemin']
        path = root / rel
        if not rel.startswith(('frontend/','backend-root/')) or '..' in Path(rel).parts or path.is_symlink() or root not in path.resolve().parents:
            raise SystemExit('Chemin inattendu')
        if not path.is_file():
            state = 'absent'
        else:
            data = path.read_bytes().replace(b'\r\n',b'\n')
            if path.name == 'application.conf':
                # Le fichier archivé a été expurgé. Ne jamais en restituer le contenu.
                ok = re.search(rb'(?m)^\s*include\s+required\(\s*classpath\(\s*"profile\.conf"\s*\)\s*\)',data)
                state = 'inclusion_seule_verifiee' if ok else 'inclusion_a_verifier'
            else:
                state = 'identique_lf' if hashlib.sha256(data).hexdigest() == row['sha256_lf'] else 'different'
        counts[state] += 1
        out.writerow([rel,row['etat_git_11a'],state])
    print(dict(counts),file=sys.stderr)
    return int(bool(set(counts) - {'identique_lf','inclusion_seule_verifiee'}))

if __name__ == '__main__':
    sys.exit(main())
