"""Contrôle structurel de la matrice du lot 10, sans dépendance externe."""
import argparse
import csv
from collections import Counter
from pathlib import Path
import sys


def lire(path):
    with path.open(encoding="utf-8-sig", newline="") as fp:
        reader = csv.DictReader(fp, delimiter=";")
        return reader.fieldnames, list(reader)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("matrice", type=Path, help="Fichier CSV rempli par l’agent")
    args = parser.parse_args()
    fields, template = lire(Path(__file__).with_name("marche-10-matrice-modele.csv"))
    cols, rows = lire(args.matrice)
    if cols != fields:
        print("En-tête incompatible. Garder les colonnes du modèle et le séparateur point-virgule.")
        return 2
    expected = {r["id"]: r for r in template}
    ids = Counter(r["id"] for r in rows)
    errors = []
    for key in sorted(expected.keys() - ids.keys()):
        errors.append(f"{key} absent")
    valid = {"Démontré", "Partiel", "Échec", "Non exécuté", "Hors périmètre"}
    for i, row in enumerate(rows, 2):
        key = row["id"]
        if None in row or None in row.values() or not key or ids[key] != 1:
            errors.append(f"Ligne {i} mal formée ou identifiant non unique")
            continue
        if key in expected and any(row[k] != expected[key][k] for k in fields[:6]):
            errors.append(f"{key} référence modifiée")
        state = row["statut"]
        if state not in valid:
            errors.append(f"{key} statut à renseigner ou inconnu")
            continue
        need = ["section", "texte_de_reference", "resultat_observe"]
        if state in {"Démontré", "Partiel", "Échec"}:
            need += ["nature_preuve", "suite_et_test", "assertion_ou_controle", "piece_et_repere"]
        if state != "Démontré":
            need.append("ecart_ou_limite")
        for field in need:
            if not row[field].strip() or row[field].strip() in {"-", "—", "?"}:
                errors.append(f"{key} champ requis manquant ({field})")
    counts = Counter(r["statut"] for r in rows)
    print(f"{len(rows)} lignes, {len(expected)} références attendues", dict(counts))
    for msg in errors[:20]:
        print(msg)
    if errors:
        print(f"{len(errors)} erreurs de structure ou de complétude")
        return 2
    print("Structure complète. Vérifier le contenu, les exclusions et les pièces séparément.")
    return 1 if any(counts[s] for s in ("Partiel", "Échec", "Non exécuté")) else 0


if __name__ == "__main__":
    sys.exit(main())
