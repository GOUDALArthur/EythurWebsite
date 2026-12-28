"""Contrôle structurel des livrables du 10D, Python 3.9+ sans dépendance."""
import argparse
import csv
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path
from zipfile import ZipFile, BadZipFile

STATUTS = {"Démontré", "Partiel", "Échec", "Non exécuté", "Hors périmètre"}
VIDES = {"", "-", "—", "?", "à vérifier", "à compléter", "todo"}
def present(s):
    return s.strip().casefold() not in VIDES

def lire(path):
    with path.open(encoding="utf-8-sig", newline="") as f:
        rows = list(csv.reader(f, delimiter=";", strict=True))
    if not rows or len(set(rows[0])) != len(rows[0]) or any(len(r) != len(rows[0]) for r in rows):
        raise ValueError(f"{path} comporte un en-tête ou des lignes invalides")
    return rows[0], rows[1:]

def inventaire(z):
    files = [i.filename for i in z.infolist() if not i.is_dir()]
    if len(set(files)) != len(files) or any(set(p.split("/")) & {"", ".", ".."} or "\\" in p or ":" in p for p in files):
        raise ValueError(f"Chemins ambigus dans {z.filename}")
    bad = z.testzip()
    if bad:
        raise ValueError(f"CRC incorrect pour {bad}")
    return {p for p in files if z.getinfo(p).file_size}

def tests(path, z, files, errors):
    header, rows = lire(path)
    if header != "passage;catégorie;suite;nom;durée;unité;statut;preuve".split(";"):
        raise ValueError("En-tête des tests différent du format 10C")
    actual, expected, final = Counter(), Counter(), Counter()
    for i, (run, cat, suite, name, duration, unit, status, p) in enumerate(rows, 2):
        if p not in files or not p.startswith("reports/" + run + "/"):
            errors.append(f"Test ligne {i} pièce absente ou passage incohérent {p}")
        if not all(map(present, (run, cat, suite, name))) or status not in {"OK","KO","IGNORÉ"}:
            errors.append(f"Test ligne {i} incomplet")
        if run == "verified":
            final[status] += 1
        if p.endswith(".xml"):
            actual[p, suite.split(".")[-1], name, status] += 1
    for p in sorted(files):
        if not (p.startswith("reports/") and p.endswith(".xml")):
            continue
        with z.open(p) as fp:
            for t in ET.parse(fp).iter("testcase"):
                state = ("KO" if t.find("error") is not None or t.find("failure") is not None
                         else "IGNORÉ" if t.find("skipped") is not None else "OK")
                expected[p, t.get("classname","").split(".")[-1], t.get("name"), state] += 1
    for label, delta in (("absent du CSV", expected-actual), ("absent des XML", actual-expected)):
        for key, n in delta.items():
            errors.append(f"{n} × {label} {key}")
    if not final or not any(p.startswith("reports/verified/") for p, *_ in expected):
        errors.append("Passage verified absent ou sans résultat XML")
    print(f"{len(rows)} résultats, dont {sum(expected.values())} cas XML attendus. Passage final", dict(final))
    return bool(final["KO"])

def matrice(path, model, files, errors):
    h, ref = lire(model)
    header, rows = lire(path)
    base = {r[0]:r[:6] for r in ref}
    if header != h or len(h) != 13 or len(base) != 220 or len(ref) != 220:
        raise ValueError("Vérifier le modèle initial et les colonnes")
    states, children = {}, defaultdict(list)
    for r in rows:
        key, state = r[0], r[6]
        if key in states:
            errors.append(f"{key} dupliqué")
        states[key] = state
        if key in base:
            if r[:6] != base[key]:
                errors.append(f"{key} référence modifiée")
        else:
            parent, _, suffix = key.rpartition(".")
            if parent not in base or not re.fullmatch("[1-9][0-9]*", suffix) or r[1] != base[parent][1]:
                errors.append(f"{key} sous-ligne invalide")
            else:
                children[parent].append(state)
        if state not in STATUTS:
            errors.append(f"{key} statut inconnu")
        required = [1,5,11]
        if state != "Non exécuté":
            required.extend([7,8,9,10])
        if state != "Démontré":
            required.append(12)
        for i in required:
            if not present(r[i]):
                errors.append(f"{key} champ requis {h[i]}")
        if r[10].strip():
            for piece in r[10].split("|"):
                p, sep, where = piece.strip().partition(" # ")
                if not sep or not present(where) or p not in files:
                    errors.append(f"{key} pièce absente ou repère invalide {piece}")
    for k in sorted(base.keys()-states.keys()):
        errors.append(f"{k} absent")
    for k, labels in children.items():
        s = states.get(k)
        if (("Échec" in labels and s != "Échec") or
            (s == "Démontré" and any(v not in {"Démontré","Hors périmètre"} for v in labels)) or
            (s == "Hors périmètre" and set(labels) != {s}) or
            (s == "Non exécuté" and set(labels)-{s,"Hors périmètre"})):
            errors.append(f"{k} statut incompatible avec ses sous-lignes")
    print("Références", dict(Counter(states.get(k,"absent") for k in base)), f"et {len(rows)-220} sous-lignes supplémentaires")
    return any(s in {"Partiel","Non exécuté","Échec"} for s in states.values())

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    folder = Path(__file__).resolve().parent
    parser.add_argument("--modele", type=Path, default=folder.parent/"marche-lot-10"/"marche-10-matrice-modele.csv")
    for k, ext in [("couverture","csv"),("tests","csv"),("sources","zip"),("visuels","zip")]:
        parser.add_argument("--"+k, type=Path, default=folder/f"marche-10d-{k}.{ext}")
    a = parser.parse_args()
    errors = []
    with ZipFile(a.sources) as src, ZipFile(a.visuels) as vis:
        sf, vf = inventaire(src), inventaire(vis)
        if not any(p.lower().endswith(".png") for p in vf):
            errors.append("Aucun PNG")
        files = {"sources/"+p for p in sf} | {"visuels/"+p for p in vf}
        opened = tests(a.tests, src, sf, errors)
        opened |= matrice(a.couverture, a.modele, files, errors)
    if errors:
        print(f"{len(errors)} erreurs de structure ou de rapprochement")
        print(*errors[:30], sep="\n")
        return 2
    print("Structure et chemins contrôlés. Relire les assertions, repères, journaux et exclusions.")
    return int(opened)

if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, BadZipFile, csv.Error, ET.ParseError, RuntimeError) as e:
        print(e, file=sys.stderr)
        sys.exit(2)
