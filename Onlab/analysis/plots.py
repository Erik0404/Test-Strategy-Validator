import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

import matplotlib

matplotlib.use("Agg")

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
import seaborn as sns
from matplotlib.lines import Line2D
from matplotlib.patches import Patch
from scipy import stats

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parent
DEFAULT_RESULTS = PROJECT / "results"
DEFAULT_GROUND_TRUTH = PROJECT / "src" / "main" / "resources" / "coverage" / "ground_truth.json"

TEXT_WIDTH_IN = 6.3
LANGS = ("hu", "en")
CATEGORIES = ("cond_pos", "cond_neg", "exp_pos", "exp_neg")
MARKERS = ("o", "s", "^", "D", "v", "P", "X", "*", "h", "<")
OUTCOMES = ("iter1", "iter2", "iter3", "failed")
OUTCOME_COLORS = {"iter1": "#1b7837", "iter2": "#7fbf7b", "iter3": "#d9f0d3", "failed": "#d6604d"}
ALL_RUNS_COLOR = "#b2182b"
FORMAL_OUTCOMES = ("EQUIVALENT", "UNDECIDED", "TOO_STRICT", "TOO_WEAK", "TOO_WEAK_AND_TOO_STRICT", "failed")
FORMAL_COLORS = {"EQUIVALENT": "#1b7837", "UNDECIDED": "#d9d9d9", "TOO_STRICT": "#f4a582",
                 "TOO_WEAK": "#d6604d", "TOO_WEAK_AND_TOO_STRICT": "#67001f", "failed": "#878787"}
WRONG_OUTCOMES = ("TOO_WEAK", "TOO_STRICT", "TOO_WEAK_AND_TOO_STRICT")

TEXT = {
    "en": {
        "manual": "Manual suite (reference)",
        "llm": "LLM test scenarios",
        "generated": "Generated suite",
        "solver": "Solver only (ablation)",
        "coverage_pct": "Object coverage [%]",
        "corr_x": "Achievable maximum (manual suite) [items]",
        "corr_y": "Covered by the generated suite [items]",
        "ideal": "Ideal (y = x)",
        "all_runs": "LLM, mean over all runs (failed = 0)",
        "requirement": "Requirement",
        "cond_pos": "Condition\nholds",
        "cond_neg": "Condition\nviolated",
        "exp_pos": "Expected\noutput",
        "exp_neg": "Forbidden\noutput",
        "category_y": "Covered items [%]",
        "iter1": "Valid at 1st attempt",
        "iter2": "Valid at 2nd attempt",
        "iter3": "Valid at 3rd attempt",
        "failed": "No valid answer",
        "share_runs": "Share of runs [%]",
        "tokens": "Tokens per run [×10³]",
        "scenarios": "Test scenarios per suite",
        "excluded": "Infeasible negative (excluded)",
        "manual_min": "Manual minimal suite",
        "heat_manual": "Manual",
        "heat_llm": "LLM",
        "heat_solver": "Solver\nonly",
        "heat_sum_llm": "Σ LLM",
        "heat_sum_solver": "Σ solver only",
        "formal_EQUIVALENT": "Equivalent to the reference",
        "formal_UNDECIDED": "Undecided (timeout)",
        "formal_TOO_STRICT": "Too strict",
        "formal_TOO_WEAK": "Too weak",
        "formal_TOO_WEAK_AND_TOO_STRICT": "Too weak and too strict",
        "formal_failed": "No valid answer",
        "formal_table_header": ["Req.", "Valid", "Equivalent", "Too weak", "Too strict", "Both", "Undecided",
                                "Coverage [\\%]"],
        "formal_table_caption": "Formalization of the new behaviour. Valid: runs with a formally valid answer "
                                "(successful/all); the next columns classify the valid answers by comparing the "
                                "generated constraints with the hidden reference rules; Coverage: mean coverage of "
                                "the valid runs, measured on the system completed with the hidden reference.",
        "na": "n/a",
        "table_header": ["Req.", "Difficulty", "Items", "Max", "Success", "Iter.", "Scen. (LLM / man.)",
                         "LLM cov. [\\%]", "All runs [\\%]", "Tokens [k]"],
        "table_solver": "Solver only [\\%]",
        "table_caption": "Benchmark summary per requirement. Max: coverage of the manual reference suite; "
                         "Iter.: mean number of LLM calls until a formally valid answer; LLM cov.: mean (and "
                         "standard deviation) of the successful runs; All runs: mean over all runs with failed "
                         "runs counted as 0\\,\\%; $\\dagger$: new behaviour, coverage measured on the system "
                         "completed with the hidden reference rules.",
    },
    "hu": {
        "manual": "Kézi készlet (referencia)",
        "llm": "LLM tesztszcenáriók",
        "generated": "Generált készlet",
        "solver": "Csak solver (abláció)",
        "coverage_pct": "Objektumlefedettség [%]",
        "corr_x": "Elérhető maximum (kézi készlet) [elem]",
        "corr_y": "A generált készlet által lefedett [elem]",
        "ideal": "Ideális (y = x)",
        "all_runs": "LLM, minden futás átlaga (bukás = 0)",
        "requirement": "Követelmény",
        "cond_pos": "Feltétel\nteljesül",
        "cond_neg": "Feltétel\nnem teljesül",
        "exp_pos": "Elvárt\nkimenet",
        "exp_neg": "Tiltott\nkimenet",
        "category_y": "Lefedett elemek [%]",
        "iter1": "Érvényes az 1. próbára",
        "iter2": "Érvényes a 2. próbára",
        "iter3": "Érvényes a 3. próbára",
        "failed": "Nincs érvényes válasz",
        "share_runs": "Futások aránya [%]",
        "tokens": "Token / futás [×10³]",
        "scenarios": "Tesztszcenáriók száma",
        "excluded": "Lehetetlen negatív (kizárva)",
        "manual_min": "Kézi minimális készlet",
        "heat_manual": "Kézi",
        "heat_llm": "LLM",
        "heat_solver": "Csak\nsolver",
        "heat_sum_llm": "Σ LLM",
        "heat_sum_solver": "Σ csak solver",
        "formal_EQUIVALENT": "Ekvivalens a referenciával",
        "formal_UNDECIDED": "Eldöntetlen (időtúllépés)",
        "formal_TOO_STRICT": "Túl szigorú",
        "formal_TOO_WEAK": "Túl gyenge",
        "formal_TOO_WEAK_AND_TOO_STRICT": "Túl gyenge és túl szigorú",
        "formal_failed": "Nincs érvényes válasz",
        "formal_table_header": ["Köv.", "Érvényes", "Ekvivalens", "Túl gyenge", "Túl szigorú", "Mindkettő",
                                "Eldöntetlen", "Lefedettség [\\%]"],
        "formal_table_caption": "Az új viselkedés formalizálása. Érvényes: formálisan érvényes választ adó "
                                "futások (sikeres/összes); a további oszlopok az érvényes válaszokat osztályozzák a "
                                "generált megszorítások és a rejtett referenciaszabályok összevetése alapján; "
                                "Lefedettség: az érvényes futások átlagos lefedettsége a rejtett referenciával "
                                "kiegészített rendszeren mérve.",
        "na": "n. a.",
        "table_header": ["Köv.", "Nehézség", "Elem", "Max", "Siker", "Iter.", "Szcen. (LLM / kézi)",
                         "LLM lef. [\\%]", "Minden futás [\\%]", "Token [ezer]"],
        "table_solver": "Csak solver [\\%]",
        "table_caption": "A benchmark összesítése követelményenként. Max: a kézi referencia-készlet "
                         "lefedettsége; Iter.: a formálisan érvényes válaszig szükséges LLM-hívások átlagos "
                         "száma; LLM lef.: a sikeres futások átlaga (és szórása); Minden futás: az összes futás "
                         "átlaga, a sikertelen futás 0\\,\\%-kal számít; $\\dagger$: új viselkedés, a lefedettséget "
                         "a rejtett referenciaszabályokkal kiegészített rendszeren mérjük.",
    },
}

DIFFICULTY_HU = {"Easy": "Könnyű", "Medium": "Közepes", "Hard": "Nehéz", "Extreme": "Extrém", "Complex": "Komplex"}

CAPTIONS = {
    "en": {
        "fig1": "Object coverage per requirement for the manual reference suite and the LLM-designed test "
                "scenarios. Bars: mean of the successful runs; dots: individual runs; red line: mean over all runs "
                "with failed runs counted as 0\\,\\%; numbers above the groups: successful/all runs; in brackets: "
                "number of coverage items; $\\dagger$: new behaviour, coverage measured on the system completed "
                "with the hidden reference.",
        "fig1b": "Object coverage per requirement for the manual reference suite, the LLM-designed test scenarios "
                "and the solver-only ablation (generated constraints without scenarios). Bars: mean of the "
                "successful runs; dots: individual runs; red line: mean over all runs with failed runs counted "
                "as 0\\,\\%; numbers above the groups: successful/all runs; in brackets: number of coverage items; "
                "$\\dagger$: new behaviour, coverage measured on the system completed with the hidden reference.",
        "fig2": "Covered items of the generated suites versus the achievable maximum determined with the manual "
                "suite. Each point is one successful run; the dashed line is perfect agreement; recall: share of "
                "the achievable items covered, pooled over the successful runs.",
        "fig3": "Coverage per coverage-item category (condition holds, condition violated, expected output, "
                "forbidden output), pooled over all requirements and successful runs.",
        "fig4": "(a) Outcome of the runs: the attempt at which Refinery accepted the answer of the LLM, or no "
                "valid answer after the last repair round. (b) Tokens consumed per run, summed over all repair "
                "rounds.",
        "fig5": "Number of test scenarios designed by the LLM per suite compared with the minimal manual suite.",
        "fig5x": "Number of test scenarios designed by the LLM per suite compared with the minimal manual suite. "
                 "Hatched: scenarios declared as negative cases that are unsatisfiable already in the system "
                 "model (without the generated constraints); they were excluded from the suite and are not "
                 "counted in the coverage.",
        "fig6": "Coverage items of all requirements, grouped by identical objects and links. A cell is the share "
                "of successful runs in which the generated suite witnessed the item (k/n); empty: the item does "
                "not belong to the requirement; –: no successful run. $\\Sigma$: pooled over all requirements. "
                "The manual reference suite witnesses every item. ¬: absence of the object or link; "
                "$\\dagger$: new behaviour.",
        "fig6b": "Coverage items of all requirements, grouped by identical objects and links. A cell is the share "
                "of successful runs in which the generated suite witnessed the item (k/n); empty: the item does "
                "not belong to the requirement; –: no successful run. $\\Sigma$: pooled over all requirements "
                "(LLM and solver-only ablation). The manual reference suite witnesses every item. ¬: absence of "
                "the object or link; $\\dagger$: new behaviour.",
        "fig7": "Formalization of the new behaviour: outcome of all runs. The constraints of every formally valid "
                "answer are compared with the hidden reference rules in every reference situation and for every "
                "expected output (can it hold / can it be absent); too weak: allows a state that the reference "
                "forbids; too strict: forbids a state that the reference allows. Numbers: runs.",
    },
    "hu": {
        "fig1": "Követelményenkénti objektumlefedettség a kézi referencia-készlet és az LLM által tervezett "
                "tesztszcenáriók esetén. Oszlop: a sikeres futások átlaga; pont: egyes futások; piros vonal: az "
                "összes futás átlaga, a sikertelen futás 0\\,\\%-kal számít; a csoportok fölött: sikeres/összes "
                "futás; zárójelben: a lefedettségi elemek száma; $\\dagger$: új viselkedés, a lefedettséget a "
                "rejtett referenciával kiegészített rendszeren mérjük.",
        "fig1b": "Követelményenkénti objektumlefedettség a kézi referencia-készlet, az LLM által tervezett "
                "tesztszcenáriók és a csak solveres abláció (generált megszorítások szcenáriók nélkül) esetén. "
                "Oszlop: a sikeres futások átlaga; pont: egyes futások; piros vonal: az összes futás átlaga, a "
                "sikertelen futás 0\\,\\%-kal számít; a csoportok fölött: sikeres/összes futás; zárójelben: a "
                "lefedettségi elemek száma; $\\dagger$: új viselkedés, a lefedettséget a rejtett referenciával "
                "kiegészített rendszeren mérjük.",
        "fig2": "A generált készletek által lefedett elemek száma a kézi készlettel meghatározott elérhető "
                "maximum függvényében. Minden pont egy sikeres futás; a szaggatott vonal a tökéletes egyezés; "
                "recall: az elérhető elemek lefedett hányada a sikeres futásokra összesítve.",
        "fig3": "Lefedettség elemkategóriánként (feltétel teljesül, feltétel nem teljesül, elvárt kimenet, "
                "tiltott kimenet), az összes követelményre és sikeres futásra összesítve.",
        "fig4": "(a) A futások kimenete: hányadik próbálkozásra fogadta el a Refinery az LLM válaszát, illetve "
                "az utolsó javítási kör után sincs érvényes válasz. (b) Futásonként felhasznált tokenek, az összes "
                "javítási körre összegezve.",
        "fig5": "Az LLM által tervezett tesztszcenáriók száma készletenként, a kézi minimális készlettel "
                "összevetve.",
        "fig5x": "Az LLM által tervezett tesztszcenáriók száma készletenként, a kézi minimális készlettel "
                 "összevetve. Sraffozva: a negatív esetként megjelölt szcenáriók, amelyek már a rendszermodellben "
                 "(a generált megszorítások nélkül) kielégíthetetlenek; ezek kikerültek a készletből, és a "
                 "lefedettségbe nem számítanak bele.",
        "fig6": "Az összes követelmény lefedettségi elemei, az azonos objektumok és kapcsolatok szerint "
                "összevonva. Cella: azon sikeres futások aránya, amelyekben a generált készlet tanúsította az "
                "elemet (k/n); üres: az elem nem tartozik a követelményhez; –: nincs sikeres futás. "
                "$\\Sigma$: az összes követelményre összesítve. A kézi referencia-készlet minden elemet lefed. "
                "¬: az objektum vagy kapcsolat hiánya; $\\dagger$: új viselkedés.",
        "fig6b": "Az összes követelmény lefedettségi elemei, az azonos objektumok és kapcsolatok szerint "
                "összevonva. Cella: azon sikeres futások aránya, amelyekben a generált készlet tanúsította az "
                "elemet (k/n); üres: az elem nem tartozik a követelményhez; –: nincs sikeres futás. "
                "$\\Sigma$: az összes követelményre összesítve (LLM és csak solveres abláció). A kézi "
                "referencia-készlet minden elemet lefed. ¬: az objektum vagy kapcsolat hiánya; "
                "$\\dagger$: új viselkedés.",
        "fig7": "Az új viselkedés formalizálása: az összes futás kimenete. Minden formálisan érvényes válasz "
                "megszorításait a rejtett referenciaszabályokkal vetjük össze minden referenciahelyzetben és "
                "minden elvárt kimenetre (lehet-e igaz / lehet-e hamis); túl gyenge: megenged egy, a referencia "
                "szerint tiltott állapotot; túl szigorú: tilt egy, a referencia szerint megengedett állapotot. "
                "Számok: futások.",
    },
}


@dataclass
class Dataset:
    reqs: list
    items: dict
    runs: pd.DataFrame
    manual: dict
    difficulty: dict
    has_base: bool
    has_scenarios: bool
    benchmark_path: Path
    manual_path: Path
    new_reqs: set

    def manual_set(self, req):
        return self.manual.get(req, {}).get("covered", set())


def split_ids(value):
    if value is None:
        return set()
    text = str(value).strip()
    if text in ("", "-", "n/a", "nan"):
        return set()
    return {part.strip() for part in text.split("|") if part.strip() and part.strip() != "-"}


def item_category(item):
    is_condition = str(item.get("traceTo", "")).startswith("C")
    negative = bool(item.get("negated")) or re.search(r"_C\d+N_|_EN_", item["id"]) is not None
    if is_condition:
        return "cond_neg" if negative else "cond_pos"
    return "exp_neg" if negative else "exp_pos"


def read_ground_truth(path):
    items, new_reqs = {}, set()
    for entry in json.loads(path.read_text(encoding="utf-8")):
        for item in entry["items"]:
            item["category"] = item_category(item)
        items[entry["reqId"]] = entry["items"]
        if entry.get("referenceRules"):
            new_reqs.add(entry["reqId"])
    return items, new_reqs


def read_benchmark(path):
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    header = [column.strip() for column in lines[0].split(",")]
    rows = []
    for line in lines[1:]:
        if not line.strip():
            continue
        # Az utolso oszlop (Error_Log) szabad szoveg: a maradek vesszok mind ebbe kerulnek.
        parts = line.split(",", len(header) - 1)
        rows.append(parts + [""] * (len(header) - len(parts)))
    raw = pd.DataFrame(rows, columns=header)

    def numeric(column):
        if column not in raw:
            return pd.Series(np.nan, index=raw.index)
        return pd.to_numeric(raw[column].str.strip(), errors="coerce")

    runs = pd.DataFrame({
        "model": raw["Model"].str.strip() if "Model" in raw else "",
        "req": raw["Req_ID"].str.strip(),
        "difficulty": raw["Difficulty"].str.strip() if "Difficulty" in raw else "",
        "run": numeric("Run_Index"),
        "success": raw["Success"].str.strip().str.lower() == "true",
        "iterations": numeric("Iterations"),
        "scenarios": numeric("Scenarios"),
        "infeasible": numeric("Infeasible_Negatives"),
        "tokens": numeric("Total_Tokens"),
        "covered_ids": raw["Covered_Item_Ids"].map(split_ids),
        "equivalence": raw["Equivalence"].str.strip() if "Equivalence" in raw else "n/a",
    })
    if "Base_Covered_Item_Ids" in raw:
        runs["base_ids"] = raw["Base_Covered_Item_Ids"].map(
            lambda value: None if value.strip() == "n/a" else split_ids(value))
    else:
        runs["base_ids"] = None
    return runs, "Scenarios" in raw


def read_manual(path):
    frame = pd.read_csv(path, dtype=str, keep_default_na=False)
    manual = {}
    for row in frame.itertuples(index=False):
        scenarios = str(getattr(row, "Scenarios", "")).strip()
        manual[row.Req_ID.strip()] = {
            "covered": split_ids(row.Covered_Item_Ids),
            "scenarios": int(scenarios) if scenarios.isdigit() else None,
        }
    return manual


def load_dataset(benchmark_path, manual_path, ground_truth_path):
    items, new_reqs = read_ground_truth(ground_truth_path)
    runs, has_scenarios = read_benchmark(benchmark_path)
    manual = read_manual(manual_path)

    reqs = [req for req in items if req in set(runs["req"])]
    missing = sorted(set(runs["req"]) - set(items))
    if missing:
        print(f"[plots] Figyelem: nincs ground truth ezekhez, kihagyva: {', '.join(missing)}")
    for req in reqs:
        if req not in manual:
            print(f"[plots] Figyelem: a kezi CSV-ben nincs {req}; futtasd ujra a 'manual' modot.")
    runs = runs[runs["req"].isin(reqs)].copy()

    universe = {req: {item["id"] for item in items[req]} for req in reqs}
    runs["total"] = runs["req"].map(lambda req: len(universe[req]))
    runs["covered"] = [len(ids & universe[req]) for ids, req in zip(runs["covered_ids"], runs["req"])]
    runs["coverage_pct"] = 100.0 * runs["covered"] / runs["total"]
    runs["coverage_all_pct"] = np.where(runs["success"], runs["coverage_pct"], 0.0)
    # A csak-solver ablacio (szcenario nelkuli generalas) csak akkor szerepel, ha a sikeres futasok
    # tobbsegenel elkeszult: nehany veletlenul idoben befejezett generalas nem reprezentativ.
    applicable = runs["success"] & ~runs["req"].isin(new_reqs)
    available = runs.loc[applicable, "base_ids"].map(lambda ids: ids is not None)
    has_base = bool(len(available)) and float(available.mean()) >= 0.5
    if not has_base:
        if available.any():
            print(f"[plots] Csak-solver ablacio kihagyva: csak {int(available.sum())}/{len(available)} sikeres "
                  f"futasnal keszult el.")
        runs["base_ids"] = None
    runs["base_covered"] = [np.nan if ids is None else len(ids & universe[req])
                            for ids, req in zip(runs["base_ids"], runs["req"])]
    runs["base_pct"] = 100.0 * runs["base_covered"] / runs["total"]
    runs["manual_covered"] = [len(manual.get(req, {}).get("covered", set()) & universe[req]) for req in runs["req"]]

    difficulty = runs.groupby("req")["difficulty"].first().to_dict()
    has_scenarios = has_scenarios and bool(runs["scenarios"].notna().any())
    return Dataset(reqs, items, runs, manual, difficulty, has_base, has_scenarios, benchmark_path, manual_path,
                   new_reqs & set(reqs))


def latest(folder, pattern):
    candidates = sorted(folder.glob(pattern))
    return candidates[-1] if candidates else None


def tag_of(benchmark_path):
    match = re.fullmatch(r"benchmark_results_(.+)\.csv", benchmark_path.name)
    return match.group(1) if match else benchmark_path.stem


def fmt(value, lang, digits=2):
    if value is None or (isinstance(value, float) and np.isnan(value)):
        return TEXT[lang]["na"]
    text = f"{value:.{digits}f}"
    return text.replace(".", ",") if lang == "hu" else text


def difficulty_label(data, req, lang):
    difficulty = data.difficulty.get(req, "")
    return DIFFICULTY_HU.get(difficulty, difficulty) if lang == "hu" else difficulty


def short_label(data, req):
    return f"{req}†" if req in data.new_reqs else req


def req_label(data, req, lang):
    return f"{short_label(data, req)}\n{difficulty_label(data, req, lang)} ({len(data.items[req])})"


def manual_covered(data, req):
    return len(data.manual_set(req) & {item["id"] for item in data.items[req]})


def correlation(x, y):
    x = np.asarray(x, dtype=float)
    y = np.asarray(y, dtype=float)
    result = {"n": int(len(x)), "pearson_r": np.nan, "pearson_p": np.nan, "spearman_rho": np.nan, "spearman_p": np.nan}
    # Konstans sorozatra (pl. minden kovetelmenyen ugyanannyi elem) a korrelacio nem ertelmezheto.
    if len(x) < 3 or np.ptp(x) == 0 or np.ptp(y) == 0:
        return result
    pearson = stats.pearsonr(x, y)
    spearman = stats.spearmanr(x, y)
    result.update(pearson_r=float(pearson.statistic), pearson_p=float(pearson.pvalue),
                  spearman_rho=float(spearman.statistic), spearman_p=float(spearman.pvalue))
    return result


def category_coverage(data):
    records = []
    ok = data.runs[data.runs["success"]]
    for req in data.reqs:
        manual_set = data.manual_set(req)
        for item in data.items[req]:
            records.append(("manual", item["category"], item["id"] in manual_set))
        for run in ok[ok["req"] == req].itertuples():
            for item in data.items[req]:
                records.append(("llm", item["category"], item["id"] in run.covered_ids))
                if run.base_ids is not None:
                    records.append(("solver", item["category"], item["id"] in run.base_ids))
    frame = pd.DataFrame(records, columns=["suite", "category", "covered"])
    return frame.groupby(["suite", "category"])["covered"].mean().mul(100).to_dict()


def wilson_interval(successes, n, z=1.959964):
    if n == 0:
        return [np.nan, np.nan]
    p = successes / n
    centre = (p + z * z / (2 * n)) / (1 + z * z / n)
    half = z * np.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n)
    return [float(centre - half), float(centre + half)]


def compute_summary(data):
    runs = data.runs
    ok = runs[runs["success"]]
    with_base = ok[ok["base_covered"].notna()]

    def pooled_recall(column):
        hits, total = 0, 0
        for run in ok.itertuples():
            reference = data.manual_set(run.req)
            ids = getattr(run, column)
            if ids is None:
                continue
            hits += len(ids & reference)
            total += len(reference)
        return hits / total if total else np.nan

    return {
        "benchmark_csv": str(data.benchmark_path),
        "manual_csv": str(data.manual_path),
        "model": ", ".join(sorted({model for model in runs["model"] if model})) or None,
        "runs": int(len(runs)),
        "successful_runs": int(len(ok)),
        "success_rate": float(len(ok) / len(runs)) if len(runs) else np.nan,
        "success_rate_ci95_wilson": wilson_interval(len(ok), len(runs)),
        "mean_coverage_all_runs_pct": float(runs["coverage_all_pct"].mean()) if len(runs) else np.nan,
        "mean_iterations_successful": float(ok["iterations"].mean()) if len(ok) else np.nan,
        "excluded_infeasible_negatives": int(ok["infeasible"].fillna(0).sum()),
        "runs_with_excluded_scenarios": int(ok["infeasible"].fillna(0).gt(0).sum()),
        "llm": {"pooled_recall_vs_manual": pooled_recall("covered_ids"),
                **correlation(ok["manual_covered"], ok["covered"])},
        "solver_only": {"pooled_recall_vs_manual": pooled_recall("base_ids"),
                        **correlation(with_base["manual_covered"], with_base["base_covered"])},
        "category_coverage_pct": {f"{suite}/{category}": value
                                  for (suite, category), value in category_coverage(data).items()},
        "existing_behaviour": subset_summary(runs[~runs["req"].isin(data.new_reqs)]),
        "new_behaviour": formalization_summary(runs[runs["req"].isin(data.new_reqs)]),
    }


def subset_summary(frame):
    ok = frame[frame["success"]]
    return {
        "runs": int(len(frame)),
        "successful_runs": int(len(ok)),
        "success_rate": float(len(ok) / len(frame)) if len(frame) else np.nan,
        "success_rate_ci95_wilson": wilson_interval(len(ok), len(frame)),
        "mean_coverage_successful_pct": float(ok["coverage_pct"].mean()) if len(ok) else np.nan,
        "mean_coverage_all_runs_pct": float(frame["coverage_all_pct"].mean()) if len(frame) else np.nan,
    }


def formalization_summary(frame):
    if frame.empty:
        return None
    ok = frame[frame["success"]]
    outcomes = [formal_outcome(run) for run in ok.itertuples()]
    equivalent = outcomes.count("EQUIVALENT")
    wrong = sum(outcomes.count(key) for key in WRONG_OUTCOMES)
    return {
        **subset_summary(frame),
        "outcomes_of_valid_answers": {key: outcomes.count(key) for key in FORMAL_OUTCOMES if key != "failed"},
        "equivalent_rate_all_runs": equivalent / len(frame),
        "equivalent_rate_ci95_wilson": wilson_interval(equivalent, len(frame)),
        # Maradek kockazat: a validacios hurok elfogadta, de a formalizalas nem ekvivalens a referenciaval.
        "accepted_but_wrong": wrong,
        "accepted_but_wrong_rate": wrong / len(ok) if len(ok) else np.nan,
        "accepted_but_wrong_ci95_wilson": wilson_interval(wrong, len(ok)),
    }


def set_style():
    sns.set_theme(context="paper", style="whitegrid", palette="colorblind")
    plt.rcParams.update({
        "font.family": "DejaVu Sans",
        "font.size": 8.5,
        "axes.titlesize": 9,
        "axes.labelsize": 8.5,
        "xtick.labelsize": 7.5,
        "ytick.labelsize": 7.5,
        "legend.fontsize": 7.5,
        "axes.spines.top": False,
        "axes.spines.right": False,
        "grid.linewidth": 0.5,
        "pdf.fonttype": 42,
        "ps.fonttype": 42,
        "savefig.dpi": 300,
    })


def suite_colors():
    palette = sns.color_palette("colorblind")
    return {"manual": "#8c8c8c", "llm": palette[0], "solver": palette[1]}


def suite_label(data, suite, lang):
    # A regi (szcenario nelkuli) CSV-ekben a generalt keszlet meg nem LLM-tervezett szcenariokbol all.
    if suite == "llm" and not data.has_scenarios:
        return TEXT[lang]["generated"]
    return TEXT[lang][suite]


def save(fig, out_dir, stem):
    for extension in ("pdf", "png"):
        fig.savefig(out_dir / f"{stem}.{extension}", bbox_inches="tight")
    plt.close(fig)


def figure_coverage(data, lang, out_dir):
    text = TEXT[lang]
    colors = suite_colors()
    ok = data.runs[data.runs["success"]]
    series = [
        ("manual", [[100.0 * manual_covered(data, req) / len(data.items[req])] for req in data.reqs]),
        ("llm", [ok.loc[ok["req"] == req, "coverage_pct"].tolist() for req in data.reqs]),
    ]
    if data.has_base:
        series.append(("solver", [ok.loc[(ok["req"] == req) & ok["base_pct"].notna(), "base_pct"].tolist()
                                  for req in data.reqs]))

    rng = np.random.default_rng(7)
    x = np.arange(len(data.reqs))
    width = 0.8 / len(series)
    fig, ax = plt.subplots(figsize=(TEXT_WIDTH_IN, 3.0))
    for k, (key, per_req) in enumerate(series):
        positions = x - 0.4 + width * (k + 0.5)
        means = [np.mean(values) if values else np.nan for values in per_req]
        ax.bar(positions, means, width * 0.9, color=colors[key], label=suite_label(data, key, lang),
               edgecolor="black", linewidth=0.4, zorder=2)
        for position, values in zip(positions, per_req):
            if len(values) > 1:
                ax.scatter(position + rng.uniform(-width * 0.2, width * 0.2, len(values)), values,
                           s=8, color="black", alpha=0.75, linewidths=0, zorder=3)
    for i, req in enumerate(data.reqs):
        runs = data.runs[data.runs["req"] == req]
        ax.text(x[i], 102, f"{int(runs['success'].sum())}/{len(runs)}", ha="center", va="bottom",
                fontsize=7, color="dimgray")
        llm_position = x[i] - 0.4 + width * 1.5
        ax.hlines(runs["coverage_all_pct"].mean(), llm_position - width * 0.45, llm_position + width * 0.45,
                  colors=ALL_RUNS_COLOR, linewidth=1.8, zorder=4)
    ax.set_xticks(x, [req_label(data, req, lang) for req in data.reqs], fontsize=6)
    ax.set_ylim(0, 112)
    ax.set_yticks(range(0, 101, 20))
    ax.set_ylabel(text["coverage_pct"])
    ax.grid(axis="x", visible=False)
    handles, labels = ax.get_legend_handles_labels()
    handles.append(Line2D([], [], color=ALL_RUNS_COLOR, linewidth=1.8))
    labels.append(text["all_runs"])
    ax.legend(handles, labels, ncol=2, loc="lower center", bbox_to_anchor=(0.5, 1.0), frameon=False)
    save(fig, out_dir, "fig1_coverage_per_requirement")
    return "fig1_coverage_per_requirement", "fig1b" if data.has_base else "fig1", "\\textwidth"


def figure_correlation(data, lang, out_dir, summary):
    text = TEXT[lang]
    colors = suite_colors()
    ok = data.runs[data.runs["success"]]
    if ok.empty:
        return None
    rng = np.random.default_rng(11)
    fig, ax = plt.subplots(figsize=(3.6, 3.4))
    for i, req in enumerate(data.reqs):
        sub = ok[ok["req"] == req]
        if sub.empty:
            continue
        marker = MARKERS[i % len(MARKERS)]
        jitter = rng.uniform(-0.3, 0.3, len(sub))
        ax.scatter(sub["manual_covered"] + jitter, sub["covered"], marker=marker, s=28,
                   color=colors["llm"], edgecolor="black", linewidth=0.4, zorder=3)
        base = sub[sub["base_covered"].notna()]
        if not base.empty:
            ax.scatter(base["manual_covered"] + rng.uniform(-0.3, 0.3, len(base)), base["base_covered"],
                       marker=marker, s=28, facecolors="none", edgecolors=colors["solver"], linewidth=0.9, zorder=2)

    limit = float(np.nanmax([ok["manual_covered"].max(), ok["covered"].max(), ok["base_covered"].max()])) + 2
    ax.plot([0, limit], [0, limit], ls="--", lw=0.8, color="gray", zorder=1)
    ax.set_xlim(0, limit)
    ax.set_ylim(0, limit)
    ax.set_aspect("equal")
    ax.set_xlabel(text["corr_x"])
    ax.set_ylabel(text["corr_y"])

    # A kezi keszlet minden kovetelmenyen 100%-os, igy az x tengely a kovetelmeny elemszama: egy
    # korrelacios egyutthato itt fokent a kovetelmenyek meretet merne, ezert a pooled recall szerepel.
    lines = [suite_label(data, "llm", lang),
             f"  recall = {fmt(summary['llm']['pooled_recall_vs_manual'], lang)} (n = {summary['llm']['n']})"]
    if data.has_base:
        lines += [text["solver"],
                  f"  recall = {fmt(summary['solver_only']['pooled_recall_vs_manual'], lang)} "
                  f"(n = {summary['solver_only']['n']})"]
    ax.text(0.03, 0.97, "\n".join(lines), transform=ax.transAxes, va="top", ha="left", fontsize=6.5,
            bbox={"boxstyle": "round,pad=0.3", "facecolor": "white", "edgecolor": "0.8"})

    handles = [Line2D([], [], ls="none", marker=MARKERS[i % len(MARKERS)], color="black", markerfacecolor="white",
                      markersize=5, label=req) for i, req in enumerate(data.reqs)]
    handles += [Line2D([], [], ls="none", marker="o", markerfacecolor=colors["llm"], markeredgecolor="black",
                       markersize=5, label=suite_label(data, "llm", lang))]
    if data.has_base:
        handles += [Line2D([], [], ls="none", marker="o", markerfacecolor="none", markeredgecolor=colors["solver"],
                           markersize=5, label=text["solver"])]
    handles += [Line2D([], [], ls="--", color="gray", lw=0.8, label=text["ideal"])]
    ax.legend(handles=handles, loc="center left", bbox_to_anchor=(1.02, 0.5), frameon=False)
    save(fig, out_dir, "fig2_correlation")
    return "fig2_correlation", "fig2", "0.85\\textwidth"


def figure_categories(data, lang, out_dir):
    text = TEXT[lang]
    colors = suite_colors()
    coverage = category_coverage(data)
    suites = ["manual", "llm"] + (["solver"] if data.has_base else [])
    x = np.arange(len(CATEGORIES))
    width = 0.8 / len(suites)
    fig, ax = plt.subplots(figsize=(TEXT_WIDTH_IN * 0.8, 2.8))
    for k, suite in enumerate(suites):
        values = [coverage.get((suite, category), np.nan) for category in CATEGORIES]
        positions = x - 0.4 + width * (k + 0.5)
        ax.bar(positions, values, width * 0.9, color=colors[suite], label=suite_label(data, suite, lang),
               edgecolor="black", linewidth=0.4, zorder=2)
        for position, value in zip(positions, values):
            if not np.isnan(value):
                ax.text(position, value + 1.5, f"{value:.0f}", ha="center", va="bottom", fontsize=6.5)
    ax.set_xticks(x, [text[category] for category in CATEGORIES])
    ax.set_ylim(0, 112)
    ax.set_yticks(range(0, 101, 20))
    ax.set_ylabel(text["category_y"])
    ax.grid(axis="x", visible=False)
    ax.legend(ncol=len(suites), loc="lower center", bbox_to_anchor=(0.5, 1.0), frameon=False)
    save(fig, out_dir, "fig3_item_categories")
    return "fig3_item_categories", "fig3", "0.85\\textwidth"


def outcome(run):
    if not run.success:
        return "failed"
    iterations = 1 if np.isnan(run.iterations) else int(run.iterations)
    return "iter1" if iterations <= 1 else "iter2" if iterations == 2 else "iter3"


def figure_reliability(data, lang, out_dir):
    text = TEXT[lang]
    runs = data.runs.copy()
    runs["outcome"] = [outcome(run) for run in runs.itertuples()]
    x = np.arange(len(data.reqs))
    fig, (ax_outcome, ax_tokens) = plt.subplots(1, 2, figsize=(TEXT_WIDTH_IN, 2.8),
                                                gridspec_kw={"width_ratios": [1.2, 1]})
    bottom = np.zeros(len(data.reqs))
    for key in OUTCOMES:
        shares = np.array([100.0 * (runs.loc[runs["req"] == req, "outcome"] == key).mean() for req in data.reqs])
        ax_outcome.bar(x, shares, 0.7, bottom=bottom, color=OUTCOME_COLORS[key], label=text[key],
                       edgecolor="black", linewidth=0.4, zorder=2)
        bottom += shares
    ax_outcome.set_xticks(x, [short_label(data, req) for req in data.reqs], rotation=45, ha="right")
    ax_outcome.set_ylim(0, 100)
    ax_outcome.set_ylabel(text["share_runs"])
    ax_outcome.set_title("(a)", loc="left")
    ax_outcome.grid(axis="x", visible=False)
    ax_outcome.legend(loc="upper center", bbox_to_anchor=(0.5, -0.32), ncol=2, frameon=False)

    tokens = [runs.loc[runs["req"] == req, "tokens"].dropna().to_numpy() / 1000.0 for req in data.reqs]
    ax_tokens.bar(x, [values.mean() if len(values) else np.nan for values in tokens], 0.6,
                  color=suite_colors()["llm"], alpha=0.55, edgecolor="black", linewidth=0.4, zorder=2)
    rng = np.random.default_rng(3)
    for i, values in enumerate(tokens):
        ax_tokens.scatter(x[i] + rng.uniform(-0.15, 0.15, len(values)), values, s=8, color="black",
                          alpha=0.75, linewidths=0, zorder=3)
    ax_tokens.set_xticks(x, [short_label(data, req) for req in data.reqs], rotation=45, ha="right")
    ax_tokens.set_ylabel(text["tokens"])
    ax_tokens.set_title("(b)", loc="left")
    ax_tokens.grid(axis="x", visible=False)
    fig.tight_layout()
    save(fig, out_dir, "fig4_reliability_and_cost")
    return "fig4_reliability_and_cost", "fig4", "\\textwidth"


def figure_suite_size(data, lang, out_dir):
    ok = data.runs[data.runs["success"] & data.runs["scenarios"].notna()]
    if not data.has_scenarios or ok.empty:
        return None
    text = TEXT[lang]
    colors = suite_colors()
    x = np.arange(len(data.reqs))
    fig, ax = plt.subplots(figsize=(TEXT_WIDTH_IN * 0.75, 2.6))
    per_req = [ok.loc[ok["req"] == req, "scenarios"].to_numpy() for req in data.reqs]
    used = np.array([values.mean() if len(values) else np.nan for values in per_req])
    ax.bar(x, used, 0.6, color=colors["llm"], edgecolor="black", linewidth=0.4, zorder=2, label=text["llm"])
    excluded = np.array([ok.loc[ok["req"] == req, "infeasible"].fillna(0).mean() for req in data.reqs])
    has_excluded = bool(np.nan_to_num(excluded).any())
    if has_excluded:
        ax.bar(x, excluded, 0.6, bottom=np.nan_to_num(used), color="white", hatch="////", edgecolor="0.35",
               linewidth=0.4, zorder=2, label=text["excluded"])
    rng = np.random.default_rng(5)
    for i, values in enumerate(per_req):
        ax.scatter(x[i] + rng.uniform(-0.15, 0.15, len(values)), values, s=8, color="black", alpha=0.75,
                   linewidths=0, zorder=3)
    manual = [data.manual.get(req, {}).get("scenarios") for req in data.reqs]
    ax.scatter(x, [np.nan if value is None else value for value in manual], marker="D", s=30,
               color=colors["manual"], edgecolor="black", linewidth=0.5, zorder=4, label=text["manual_min"])
    ax.set_xticks(x, [short_label(data, req) for req in data.reqs])
    ax.set_ylabel(text["scenarios"])
    ax.yaxis.get_major_locator().set_params(integer=True)
    ax.set_ylim(bottom=0)
    ax.grid(axis="x", visible=False)
    ax.legend(loc="lower center", bbox_to_anchor=(0.5, 1.0), ncol=2, frameon=False)
    save(fig, out_dir, "fig5_suite_size")
    return "fig5_suite_size", "fig5x" if has_excluded else "fig5", "0.75\\textwidth"


def item_label(item):
    prefix = "¬ " if item.get("negated") else ""
    if item["kind"] == "OBJECT":
        return prefix + item["type"]
    if item.get("source"):
        return f"{prefix}{item['type']} @ {item['source']}"
    return f"{prefix}{item['relation']}: {item['type']}"


def item_key(item):
    # Azonos objektum / kapcsolat = azonos minta; a guard (melyik teszteseteben) nem resze a kulcsnak.
    return (item["kind"], item.get("relation") or "", item.get("source") or item.get("sourceType") or "",
            item.get("target") or "", item["type"], bool(item.get("negated")))


def figure_items_aggregated(data, lang, out_dir):
    text = TEXT[lang]
    ok = data.runs[data.runs["success"]]
    rows = {}
    for req in data.reqs:
        runs_req = ok[ok["req"] == req]
        base_runs = [ids for ids in runs_req["base_ids"] if ids is not None]
        for item in data.items[req]:
            row = rows.setdefault(item_key(item), {"label": item_label(item), "category": item["category"],
                                                    "cells": {}, "solver": [0, 0]})
            cell = row["cells"].setdefault(req, [0, 0])
            cell[0] += sum(item["id"] in ids for ids in runs_req["covered_ids"])
            cell[1] += len(runs_req)
            row["solver"][0] += sum(item["id"] in ids for ids in base_runs)
            row["solver"][1] += len(base_runs)
    if not rows:
        return None
    order = sorted(rows.values(), key=lambda row: (CATEGORIES.index(row["category"]),
                                                   row["label"].lstrip("¬ ").lower(), row["label"]))
    columns = [short_label(data, req) for req in data.reqs] + [text["heat_sum_llm"]]
    if data.has_base:
        columns.append(text["heat_sum_solver"])

    values, labels = [], []
    for row in order:
        row_values, row_labels = [], []
        hits_total = runs_total = 0
        for req in data.reqs:
            cell = row["cells"].get(req)
            if cell is None:
                row_values.append(np.nan)
                row_labels.append("")
            elif cell[1] == 0:
                row_values.append(np.nan)
                row_labels.append("–")
            else:
                row_values.append(cell[0] / cell[1])
                row_labels.append(f"{cell[0]}/{cell[1]}")
                hits_total += cell[0]
                runs_total += cell[1]
        row_values.append(hits_total / runs_total if runs_total else np.nan)
        row_labels.append(f"{hits_total}/{runs_total}" if runs_total else "–")
        if data.has_base:
            hits, total = row["solver"]
            row_values.append(hits / total if total else np.nan)
            row_labels.append(f"{hits}/{total}" if total else "–")
        values.append(row_values)
        labels.append(row_labels)
    frame = pd.DataFrame(values, index=[row["label"] for row in order], columns=columns)

    fig, ax = plt.subplots(figsize=(TEXT_WIDTH_IN, 0.13 * len(order) + 1.1))
    sns.heatmap(frame, cmap="Blues", vmin=0, vmax=1, cbar=False, linewidths=0.5, linecolor="white",
                mask=frame.isna(), ax=ax)
    for i, row_labels in enumerate(labels):
        for j, label in enumerate(row_labels):
            if label:
                value = values[i][j]
                dark = not np.isnan(value) and value > 0.6
                ax.text(j + 0.5, i + 0.5, label, ha="center", va="center", fontsize=4.6,
                        color="white" if dark else "black")
    ax.axvline(len(data.reqs), color="black", linewidth=0.8)
    boundaries = [i for i in range(1, len(order)) if order[i]["category"] != order[i - 1]["category"]]
    for boundary in boundaries:
        ax.axhline(boundary, color="black", linewidth=0.8)
    starts = [0] + boundaries
    ends = boundaries + [len(order)]
    for start, end in zip(starts, ends):
        ax.text(len(columns) + 0.15, (start + end) / 2, text[order[start]["category"]].replace("\n", " "),
                rotation=270, ha="left", va="center", fontsize=6)
    ax.xaxis.tick_top()
    ax.tick_params(length=0)
    ax.set_xticklabels(columns, rotation=90, fontsize=6)
    ax.set_yticklabels(frame.index, fontsize=6)
    save(fig, out_dir, "fig6_items_aggregated")
    # Egesz oldalas abra: a LaTeX-ben a szelesseg mellett a magassag is korlatozott.
    return ("fig6_items_aggregated", "fig6b" if data.has_base else "fig6",
            "\\textwidth,height=0.9\\textheight,keepaspectratio")


def formal_outcome(run):
    if not run.success:
        return "failed"
    value = str(run.equivalence)
    return value if value in FORMAL_OUTCOMES else "UNDECIDED"


def figure_formalization(data, lang, out_dir):
    reqs = [req for req in data.reqs if req in data.new_reqs]
    if not reqs:
        return None
    text = TEXT[lang]
    runs = data.runs[data.runs["req"].isin(reqs)].copy()
    runs["formal"] = [formal_outcome(run) for run in runs.itertuples()]
    y = np.arange(len(reqs))
    left = np.zeros(len(reqs))
    fig, ax = plt.subplots(figsize=(TEXT_WIDTH_IN * 0.8, 0.5 * len(reqs) + 1.3))
    for key in FORMAL_OUTCOMES:
        counts = np.array([(runs.loc[runs["req"] == req, "formal"] == key).sum() for req in reqs])
        totals = np.array([max((runs["req"] == req).sum(), 1) for req in reqs])
        shares = 100.0 * counts / totals
        ax.barh(y, shares, 0.6, left=left, color=FORMAL_COLORS[key], edgecolor="black", linewidth=0.4,
                label=text["formal_" + key], zorder=2)
        for i, count in enumerate(counts):
            if count:
                dark = key in ("EQUIVALENT", "TOO_WEAK", "TOO_WEAK_AND_TOO_STRICT", "failed")
                ax.text(left[i] + shares[i] / 2, y[i], str(count), ha="center", va="center", fontsize=6.5,
                        color="white" if dark else "black", zorder=3)
        left += shares
    ax.set_yticks(y, [req_label(data, req, lang) for req in reqs])
    ax.invert_yaxis()
    ax.set_xlim(0, 100)
    ax.set_xlabel(text["share_runs"])
    ax.grid(axis="y", visible=False)
    ax.legend(loc="upper center", bbox_to_anchor=(0.5, -0.32), ncol=3, frameon=False)
    save(fig, out_dir, "fig7_formalization")
    return "fig7_formalization", "fig7", "0.8\\textwidth"


def latex_formalization_table(data, lang):
    reqs = [req for req in data.reqs if req in data.new_reqs]
    if not reqs:
        return None
    text = TEXT[lang]
    rows = []
    for req in reqs:
        runs = data.runs[data.runs["req"] == req]
        ok = runs[runs["success"]]
        outcomes = [formal_outcome(run) for run in ok.itertuples()]
        cells = [short_label(data, req).replace("_", "\\_").replace("†", "$^\\dagger$"),
                 f"{len(ok)}/{len(runs)}"]
        cells += [str(outcomes.count(key)) for key in ("EQUIVALENT",) + WRONG_OUTCOMES + ("UNDECIDED",)]
        cells.append(fmt(ok["coverage_pct"].mean() if len(ok) else np.nan, lang, 1))
        rows.append(" & ".join(cells) + " \\\\")
    return "\n".join([
        "% \\usepackage{booktabs}",
        "\\begin{table}[htbp]",
        "  \\centering",
        "  \\small",
        f"  \\caption{{{text['formal_table_caption']}}}",
        "  \\label{tab:formalization}",
        "  \\begin{tabular}{lrrrrrrr}",
        "    \\toprule",
        "    " + " & ".join(text["formal_table_header"]) + " \\\\",
        "    \\midrule",
        *["    " + row for row in rows],
        "    \\bottomrule",
        "  \\end{tabular}",
        "\\end{table}",
        "",
    ])


def requirement_summary(data):
    rows = []
    for req in data.reqs:
        runs = data.runs[data.runs["req"] == req]
        ok = runs[runs["success"]]
        rows.append({
            "Req_ID": req,
            "Difficulty": data.difficulty.get(req, ""),
            "Items": len(data.items[req]),
            "Manual_Max": manual_covered(data, req),
            "Manual_Scenarios": data.manual.get(req, {}).get("scenarios"),
            "Runs": len(runs),
            "Successful_Runs": len(ok),
            "Mean_Iterations": ok["iterations"].mean() if len(ok) else np.nan,
            "Mean_LLM_Scenarios": ok["scenarios"].mean() if data.has_scenarios and len(ok) else np.nan,
            "Excluded_Infeasible_Negatives": int(ok["infeasible"].fillna(0).sum()),
            "LLM_Coverage_Mean_Pct": ok["coverage_pct"].mean() if len(ok) else np.nan,
            "LLM_Coverage_Std_Pct": ok["coverage_pct"].std(ddof=1) if len(ok) > 1 else np.nan,
            "LLM_Coverage_AllRuns_Pct": runs["coverage_all_pct"].mean(),
            "Solver_Only_Coverage_Mean_Pct": ok["base_pct"].mean() if data.has_base and len(ok) else np.nan,
            "Mean_Tokens": runs["tokens"].mean(),
            "New_Behaviour": req in data.new_reqs,
            "Equivalent_Runs": sum(formal_outcome(run) == "EQUIVALENT" for run in ok.itertuples())
            if req in data.new_reqs else None,
        })
    return pd.DataFrame(rows)


def latex_table(summary, data, lang):
    text = TEXT[lang]
    rows = []
    for row in summary.itertuples(index=False):
        manual_scenarios = "–" if row.Manual_Scenarios is None or pd.isna(row.Manual_Scenarios) \
            else str(int(row.Manual_Scenarios))
        coverage = fmt(row.LLM_Coverage_Mean_Pct, lang, 1)
        if not pd.isna(row.LLM_Coverage_Std_Pct):
            coverage += " $\\pm$ " + fmt(row.LLM_Coverage_Std_Pct, lang, 1)
        cells = [
            short_label(data, row.Req_ID).replace("_", "\\_").replace("†", "$^\\dagger$"),
            difficulty_label(data, row.Req_ID, lang),
            str(row.Items),
            str(row.Manual_Max),
            f"{row.Successful_Runs}/{row.Runs}",
            fmt(row.Mean_Iterations, lang, 1),
            f"{fmt(row.Mean_LLM_Scenarios, lang, 1)} / {manual_scenarios}",
            coverage,
            fmt(row.LLM_Coverage_AllRuns_Pct, lang, 1),
        ]
        if data.has_base:
            cells.append(fmt(row.Solver_Only_Coverage_Mean_Pct, lang, 1))
        cells.append(fmt(row.Mean_Tokens / 1000.0, lang, 1))
        rows.append(" & ".join(cells) + " \\\\")
    header = list(text["table_header"])
    if data.has_base:
        header.insert(-1, text["table_solver"])
    return "\n".join([
        "% \\usepackage{booktabs}",
        "\\begin{table}[htbp]",
        "  \\centering",
        "  \\small",
        f"  \\caption{{{text['table_caption']}}}",
        "  \\label{tab:benchmark-summary}",
        "  \\begin{tabular}{llrrrrcrrr" + ("r" if data.has_base else "") + "}",
        "    \\toprule",
        "    " + " & ".join(header) + " \\\\",
        "    \\midrule",
        *["    " + row for row in rows],
        "    \\bottomrule",
        "  \\end{tabular}",
        "\\end{table}",
        "",
    ])


def figures_tex(entries, lang):
    lines = ["% \\usepackage{graphicx}; \\graphicspath{{<path to this folder>/}}", ""]
    for stem, key, width, *extra in entries:
        caption = CAPTIONS[lang][key].format(req=extra[0] if extra else "")
        label = stem.replace("_", "-")
        lines += [
            "\\begin{figure}[htbp]",
            "  \\centering",
            f"  \\includegraphics[width={width}]{{{stem}}}",
            f"  \\caption{{{caption}}}",
            f"  \\label{{fig:{label}}}",
            "\\end{figure}",
            "",
        ]
    return "\n".join(lines)


def to_jsonable(value):
    if isinstance(value, dict):
        return {key: to_jsonable(inner) for key, inner in value.items()}
    if isinstance(value, (list, tuple)):
        return [to_jsonable(inner) for inner in value]
    if isinstance(value, float) and np.isnan(value):
        return None
    if isinstance(value, (np.floating, np.integer)):
        return to_jsonable(value.item())
    return value


def main():
    parser = argparse.ArgumentParser(description="Szakdolgozatba illo abrak es tablazat a benchmark eredmenyeibol.")
    parser.add_argument("--benchmark", type=Path, help="benchmark_results_*.csv (alapertelmezes: a legfrissebb)")
    parser.add_argument("--manual", type=Path, help="manual_coverage_*.csv (alapertelmezes: a legfrissebb)")
    parser.add_argument("--ground-truth", type=Path, default=DEFAULT_GROUND_TRUTH)
    parser.add_argument("--results", type=Path, default=DEFAULT_RESULTS)
    parser.add_argument("--out", type=Path, help="kimeneti mappa (alapertelmezes: results/figures_<idobelyeg>)")
    parser.add_argument("--lang", choices=("hu", "en", "both"), default="both",
                        help="az abrak es tablazatok nyelve (alapertelmezes: both)")
    args = parser.parse_args()
    langs = LANGS if args.lang == "both" else (args.lang,)

    benchmark = args.benchmark or latest(args.results, "benchmark_results_*.csv")
    manual = args.manual or latest(args.results, "manual_coverage_*.csv")
    if benchmark is None or manual is None:
        print(f"[plots] Hianyzo bemenet a(z) {args.results} mappaban: futtasd elobb a 'manual' es a 'benchmark' "
              f"modot.", file=sys.stderr)
        return 2
    out_dir = args.out or args.results / f"figures_{tag_of(benchmark)}"

    data = load_dataset(benchmark, manual, args.ground_truth)
    if not data.reqs:
        print("[plots] A benchmark CSV-ben nincs a ground truth-ban szereplo kovetelmeny.", file=sys.stderr)
        return 2
    set_style()
    summary = compute_summary(data)
    table = requirement_summary(data)

    out_dir.mkdir(parents=True, exist_ok=True)
    for lang in langs:
        lang_dir = out_dir / lang
        lang_dir.mkdir(exist_ok=True)
        entries = [
            figure_coverage(data, lang, lang_dir),
            figure_correlation(data, lang, lang_dir, summary),
            figure_categories(data, lang, lang_dir),
            figure_reliability(data, lang, lang_dir),
            figure_suite_size(data, lang, lang_dir),
            figure_items_aggregated(data, lang, lang_dir),
            figure_formalization(data, lang, lang_dir),
        ]
        (lang_dir / "figures.tex").write_text(figures_tex([entry for entry in entries if entry], lang),
                                              encoding="utf-8")
        (lang_dir / "table_summary.tex").write_text(latex_table(table, data, lang), encoding="utf-8")
        formal_table = latex_formalization_table(data, lang)
        if formal_table:
            (lang_dir / "table_formalization.tex").write_text(formal_table, encoding="utf-8")

    table.to_csv(out_dir / "table_summary.csv", index=False)
    (out_dir / "summary.json").write_text(json.dumps(to_jsonable(summary), indent=2, ensure_ascii=False),
                                          encoding="utf-8")

    with pd.option_context("display.width", 160, "display.max_columns", 20, "display.precision", 1):
        print(table.drop(columns=["Difficulty"]).to_string(index=False))
    llm, solver = summary["llm"], summary["solver_only"]
    low, high = summary["success_rate_ci95_wilson"]
    print(f"\nModell: {summary['model'] or 'n/a'}")
    print(f"Sikeres futasok: {summary['successful_runs']}/{summary['runs']} "
          f"(95% CI: {fmt(100 * low, 'en', 0)}-{fmt(100 * high, 'en', 0)}%)")
    print(f"Lefedettseg minden futasra (bukas = 0): {fmt(summary['mean_coverage_all_runs_pct'], 'en', 1)}%")
    print(f"LLM:         recall = {fmt(llm['pooled_recall_vs_manual'], 'en', 3)} (n = {llm['n']})")
    if data.has_base:
        print(f"Csak solver: recall = {fmt(solver['pooled_recall_vs_manual'], 'en', 3)} (n = {solver['n']})")
    formal = summary["new_behaviour"]
    if formal:
        print(f"Uj viselkedes: {formal['successful_runs']}/{formal['runs']} ervenyes, ekvivalens: "
              f"{formal['outcomes_of_valid_answers']['EQUIVALENT']}, elfogadva de hibas: {formal['accepted_but_wrong']} "
              f"({formal['outcomes_of_valid_answers']})")
    print(f"\nAbrak es tablazatok: {out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
