#!/usr/bin/env python3
"""Offline population prior fitter for Petrichor's hierarchical comfort recommender.

Reads the 1,000 synthetic outfit reviews from `merge_kit.zip` and `browser_reviews/jsons/`,
enforces the strict Day-0 feature boundary (temperature, rain, and WarmthEncoding signals only),
runs a leak-free Stratified Group Split by `comparison_id` (70/15/15), fits the FeatureScaler,
ordinal probit thermal estimates and direct ridge rating weights, evaluates
on the untouched 15% test split, and prints formatted Kotlin constants for `PopulationPrior.kt`.

Uses only Python's standard library.
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import math
import random
import zipfile
from collections import defaultdict
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

# ---------------------------------------------------------------------------
# WarmthEncoding.kt constants and offline fitting parameters
# ---------------------------------------------------------------------------

MATERIAL_WARMTH: dict[str, float] = {
    "WOOL": 1.00,
    "LEATHER": 0.80,
    "COTTON": 0.60,
    "POLYESTER": 0.50,
    "MIX": 0.50,
    "UNKNOWN": 0.50,
    "SILK": 0.40,
    "LINEN": 0.20,
}

# Keep in sync with BuiltInClothingTypes.kt and FeatureExtractor.kt.
TYPE_WARMTH_BY_NAME: dict[str, float] = {
    "T-Shirts": 0.30,
    "Hoodies": 0.85,
    "Sweaters": 0.75,
    "Shirts": 0.40,
    "Jackets": 1.00,
    "Jeans": 0.60,
    "Pants": 0.55,
    "Shorts": 0.20,
    "Dresses": 0.90,
    "Sneakers": 0.30,
    "Caps": 0.30,
    "Ties": 0.0,
    "Longsleeves": 0.55,
    "Vests": 0.60,
    "Blazers": 0.65,
    "Coats": 1.00,
    "Skirts": 0.45,
    "Leggings": 0.55,
    "Joggers": 0.70,
    "Boots": 0.80,
    "Rain Boots": 0.90,
    "Beanies": 0.70,
    "Hats": 0.40,
    "Belts": 0.0,
    "Scarves": 0.20,
    "Gloves": 0.30,
    "Sunglasses": 0.0,
}

FOOTWEAR_WARMTH_WEIGHT = 0.20

SUPERTYPE_FALLBACK_WARMTH: dict[str, float] = {
    "UPPER_BODY": 0.50,
    "LOWER_BODY": 0.50,
    "FULL_BODY": 0.80,
    "FOOTWEAR": 0.30,
    "HEADWEAR": 0.30,
    "ACCESSORIES": 0.0,
}

ZONES_FOR_SUPERTYPE: dict[str, tuple[str, ...]] = {
    "HEADWEAR": ("HEAD",),
    "UPPER_BODY": ("UPPER",),
    "LOWER_BODY": ("LOWER",),
    "FULL_BODY": ("UPPER", "LOWER"),
    "FOOTWEAR": ("FEET",),
    "ACCESSORIES": (),
}

# Analytical starting point for the offline thermal fit
THERMAL_PRIOR_IDEAL_INTERCEPT = 2.4
THERMAL_PRIOR_IDEAL_SLOPE = 0.07
THERMAL_PRIOR_RAINY_IDEAL_BONUS = 0.2
THERMAL_PRIOR_SENSATION_SCALE = 3.0
THERMAL_PRIOR_VARIANCES = [0.8, 0.15, 0.15, 0.15, 0.15, 0.15, 0.15, 0.06, 0.06, 0.06]

# Regularisation for the offline rating fit
RATING_OBSERVATION_VARIANCE = 0.64
RATING_PRIOR_VARIANCES = [2.0, 0.8, 0.8, 0.8, 0.8, 0.8, 0.8, 0.4, 0.4, 0.4]

# Legacy hand-tuned priorIdealWarmth (for benchmark comparison)
LEGACY_RAINY_BONUS = 0.3

CORE_FEATURE_COUNT = 10
REVIEW_FIELDS = {"reasoning", "comfort_score", "thermal_sensation", "got_wet", "wetness_details"}
VERDICTS = {"too_cold", "perfect", "too_warm"}
MIN_IDEAL_WARMTH = 0.20
MAX_IDEAL_WARMTH = 2.60
COMFORT_VERDICT_BOUNDARY = 0.45
COMFORT_THERMAL_SIGMA = 0.75
SPLIT_SEED = 42


@dataclass(frozen=True)
class RawOutfitSignals:
    temp_c: float
    is_rainy: bool
    warmth_upper: float
    warmth_lower: float
    warmth_head_and_feet: float
    layer_count_upper: float

    @property
    def total_warmth(self) -> float:
        return self.warmth_upper + self.warmth_lower


@dataclass(frozen=True)
class FeatureScaler:
    temp_c_mean: float
    temp_c_std: float
    warmth_upper_mean: float
    warmth_upper_std: float
    warmth_lower_mean: float
    warmth_lower_std: float
    warmth_head_and_feet_mean: float
    warmth_head_and_feet_std: float
    layer_count_upper_mean: float
    layer_count_upper_std: float
    total_warmth_mean: float
    total_warmth_std: float


@dataclass(frozen=True)
class WalkSample:
    sample_id: int
    group_key: str
    comparison_id: str | None
    comparison_kind: str
    thermal_sensitivity: str
    raw: RawOutfitSignals
    comfort_score: int
    thermal_sensation: str


@dataclass(frozen=True)
class HoldoutMetrics:
    mae: float
    log_loss: float
    brier: float
    one_layer_concordance: float


# ---------------------------------------------------------------------------
# Normal distribution & linear algebra helpers (pure stdlib)
# ---------------------------------------------------------------------------

SQRT_2 = math.sqrt(2.0)
INV_SQRT_2PI = 1.0 / math.sqrt(2.0 * math.pi)
TAIL_GUARD_Z = 6.0
MAX_DELTA2 = 0.999999


def norm_pdf(z: float) -> float:
    return INV_SQRT_2PI * math.exp(-0.5 * z * z)


def norm_cdf(z: float) -> float:
    return 0.5 * math.erfc(-z / SQRT_2)


def upper_tail_mills_ratio(z: float) -> tuple[float, float]:
    """Inverse Mills ratio m(z) = phi(z) / (1 - Phi(z)) and (m(z) - z)."""
    if z <= TAIL_GUARD_Z:
        tail = norm_cdf(-z)
        m = norm_pdf(z) / tail if tail > 0.0 else 0.0
        return m, m - z
    denom = z
    for k in range(10, 1, -1):
        denom = z + float(k) / denom
    m_minus_z = 1.0 / denom
    return z + m_minus_z, m_minus_z


def truncated_normal_delta_moments(
    verdict: str,
    mu: float,
    s: float,
    tau: float,
) -> tuple[float, float]:
    """Exact mirror of BayesianThermalModel.truncatedNormalDeltaMoments."""
    if verdict == "too_cold":
        beta = (-tau - mu) / s
        m, m_minus = upper_tail_mills_ratio(-beta)
        return -m, max(0.0, min(MAX_DELTA2, m * m_minus))
    if verdict == "too_warm":
        alpha = (tau - mu) / s
        m, m_minus = upper_tail_mills_ratio(alpha)
        return m, max(0.0, min(MAX_DELTA2, m * m_minus))
    # perfect
    alpha = (-tau - mu) / s
    beta = (tau - mu) / s
    if alpha > TAIL_GUARD_Z:
        return _perfect_right_tail_moments(alpha, beta)
    if beta < -TAIL_GUARD_Z:
        pos_d1, d2 = _perfect_right_tail_moments(-beta, -alpha)
        return -pos_d1, d2
    z = norm_cdf(beta) - norm_cdf(alpha)
    if z <= 1e-12:
        delta = beta - alpha
        d1 = 0.5 * (alpha + beta)
        d2 = max(0.0, min(MAX_DELTA2, 1.0 - delta * delta / 12.0))
        return d1, d2
    phi_a = norm_pdf(alpha)
    phi_b = norm_pdf(beta)
    d1 = (phi_a - phi_b) / z
    d2 = max(0.0, min(MAX_DELTA2, d1 * d1 - (alpha * phi_a - beta * phi_b) / z))
    return d1, d2


def _perfect_right_tail_moments(alpha: float, beta: float) -> tuple[float, float]:
    delta = beta - alpha
    ratio_exp = math.exp(-0.5 * delta * (alpha + beta))
    m_alpha, m_alpha_minus = upper_tail_mills_ratio(alpha)
    m_beta, _ = upper_tail_mills_ratio(beta)
    denom = 1.0 / m_alpha - ratio_exp / m_beta
    if ratio_exp < 1e-15:
        return m_alpha, max(0.0, min(MAX_DELTA2, m_alpha * m_alpha_minus))
    if denom <= 1e-12:
        d1 = 0.5 * (alpha + beta)
        d2 = max(0.0, min(MAX_DELTA2, 1.0 - delta * delta / 12.0))
        return d1, d2
    d1 = (1.0 - ratio_exp) / denom
    bracket = (alpha - beta * ratio_exp) / denom
    d2 = max(0.0, min(MAX_DELTA2, d1 * d1 - bracket))
    return d1, d2


def solve_linear_system(a: list[list[float]], b: list[float]) -> list[float]:
    """Gaussian elimination with partial pivoting for small dense systems (d = 10)."""
    n = len(b)
    mat = [row[:] + [b[i]] for i, row in enumerate(a)]
    for col in range(n):
        pivot = max(range(col, n), key=lambda r: abs(mat[r][col]))
        if abs(mat[pivot][col]) < 1e-15:
            raise ValueError("Singular matrix in linear solver")
        mat[col], mat[pivot] = mat[pivot], mat[col]
        piv_val = mat[col][col]
        for j in range(col, n + 1):
            mat[col][j] /= piv_val
        for r in range(n):
            if r != col:
                factor = mat[r][col]
                if factor != 0.0:
                    for j in range(col, n + 1):
                        mat[r][j] -= factor * mat[col][j]
    return [mat[i][n] for i in range(n)]


def dot(u: list[float], v: list[float]) -> float:
    return sum(a * b for a, b in zip(u, v))


# ---------------------------------------------------------------------------
# Feature extraction & scaling (exact mirror of WarmthEncoding & FeatureExtractor)
# ---------------------------------------------------------------------------


def extract_raw_signals(walk: dict) -> RawOutfitSignals:
    """Strictly extract Day-0 signals only: tempC, isRainy, and WarmthEncoding outputs."""
    weather = walk["weather"]
    temp_c = float(weather["temperature_c"])
    is_rainy = bool(weather["is_rainy"])

    warmth_upper = 0.0
    warmth_lower = 0.0
    warmth_head = 0.0
    warmth_feet = 0.0
    warmth_accessories = 0.0
    layer_count_upper = 0

    for item in walk["outfit"]:
        ctype = item["clothing_type"]
        supertype = item["supertype"]
        material = item["app_material"]
        mat_w = MATERIAL_WARMTH.get(material, 0.5)
        type_w = TYPE_WARMTH_BY_NAME.get(ctype, SUPERTYPE_FALLBACK_WARMTH.get(supertype, 0.0))
        piece_w = mat_w * type_w
        zones = ZONES_FOR_SUPERTYPE.get(supertype, ())
        if "UPPER" in zones:
            warmth_upper += piece_w
            layer_count_upper += 1
        if "LOWER" in zones:
            warmth_lower += piece_w
        if "HEAD" in zones:
            warmth_head += piece_w
        if "FEET" in zones:
            warmth_feet += piece_w
        if supertype == "ACCESSORIES" and type_w > 0.0:
            warmth_accessories += piece_w

    return RawOutfitSignals(
        temp_c=temp_c,
        is_rainy=is_rainy,
        warmth_upper=warmth_upper,
        warmth_lower=warmth_lower,
        warmth_head_and_feet=warmth_head + FOOTWEAR_WARMTH_WEIGHT * warmth_feet + warmth_accessories,
        layer_count_upper=float(layer_count_upper),
    )


def mean_and_std(values: list[float], min_std: float = 1e-3) -> tuple[float, float]:
    """Sample mean and standard deviation (ddof=1), matching StatsFacade.meanAndStd."""
    n = len(values)
    if n == 0:
        return 0.0, 1.0
    mean = sum(values) / n
    if n < 2:
        return mean, 1.0
    var = sum((v - mean) ** 2 for v in values) / (n - 1)
    std = math.sqrt(var)
    return mean, (std if math.isfinite(std) and std >= min_std else 1.0)


def fit_scaler(samples: list[WalkSample]) -> FeatureScaler:
    t_m, t_s = mean_and_std([s.raw.temp_c for s in samples])
    u_m, u_s = mean_and_std([s.raw.warmth_upper for s in samples])
    l_m, l_s = mean_and_std([s.raw.warmth_lower for s in samples])
    hf_m, hf_s = mean_and_std([s.raw.warmth_head_and_feet for s in samples])
    ly_m, ly_s = mean_and_std([s.raw.layer_count_upper for s in samples])
    tot_m, tot_s = mean_and_std([s.raw.total_warmth for s in samples])
    return FeatureScaler(
        temp_c_mean=t_m,
        temp_c_std=t_s,
        warmth_upper_mean=u_m,
        warmth_upper_std=u_s,
        warmth_lower_mean=l_m,
        warmth_lower_std=l_s,
        warmth_head_and_feet_mean=hf_m,
        warmth_head_and_feet_std=hf_s,
        layer_count_upper_mean=ly_m,
        layer_count_upper_std=ly_s,
        total_warmth_mean=tot_m,
        total_warmth_std=tot_s,
    )


def build_core_features(raw: RawOutfitSignals, scaler: FeatureScaler) -> list[float]:
    temp_std = (raw.temp_c - scaler.temp_c_mean) / scaler.temp_c_std
    rain_flag = 1.0 if raw.is_rainy else 0.0
    upper_std = (raw.warmth_upper - scaler.warmth_upper_mean) / scaler.warmth_upper_std
    lower_std = (raw.warmth_lower - scaler.warmth_lower_mean) / scaler.warmth_lower_std
    head_feet_std = (raw.warmth_head_and_feet - scaler.warmth_head_and_feet_mean) / scaler.warmth_head_and_feet_std
    layers_std = (raw.layer_count_upper - scaler.layer_count_upper_mean) / scaler.layer_count_upper_std
    total_std = (raw.total_warmth - scaler.total_warmth_mean) / scaler.total_warmth_std
    return [
        1.0,
        temp_std,
        rain_flag,
        upper_std,
        lower_std,
        head_feet_std,
        layers_std,
        temp_std * total_std,
        total_std * total_std,
        rain_flag * upper_std,
    ]


# ---------------------------------------------------------------------------
# Dataset loading, unwrapping & validation
# ---------------------------------------------------------------------------


def unwrap_review_payload(payload: object) -> dict:
    """Unwrap single-key batch wrappers such as `{"0101-0110": {"batch_id": ..., "reviews": [...]}}`."""
    if isinstance(payload, dict) and "batch_id" not in payload and len(payload) == 1:
        inner = next(iter(payload.values()))
        if isinstance(inner, dict) and "batch_id" in inner:
            return inner
    if not isinstance(payload, dict):
        raise ValueError("Review payload must be a JSON object")
    return payload


def load_validated_reviews(reviews_dir: Path, batches: dict[str, list[int]]) -> dict[int, dict]:
    files = sorted(reviews_dir.glob("*.json"))
    if not files:
        raise ValueError(f"No JSON files found in {reviews_dir}")
    labels: dict[int, dict] = {}
    for path in files:
        raw_payload = json.loads(path.read_text(encoding="utf-8-sig"))
        payload = unwrap_review_payload(raw_payload)
        batch_id = payload["batch_id"]
        if batch_id not in batches:
            raise ValueError(f"{path.name}: unknown batch_id {batch_id!r}")
        allowed_ids = set(batches[batch_id])
        reviews = payload["reviews"]
        if not isinstance(reviews, list):
            raise ValueError(f"{path.name}: reviews must be a list")
        for row in reviews:
            idx = row["sample_id"]
            review = row["review"]
            if type(idx) is not int or idx not in allowed_ids:
                raise ValueError(f"{path.name}: unexpected sample_id {idx!r}")
            if not isinstance(review, dict) or set(review) != REVIEW_FIELDS:
                raise ValueError(f"{path.name}: incorrect review fields for sample {idx}")
            score = review["comfort_score"]
            if type(score) is not int or not 1 <= score <= 5:
                raise ValueError(f"{path.name}: invalid comfort_score {score!r} for sample {idx}")
            if review["thermal_sensation"] not in VERDICTS or type(review["got_wet"]) is not bool:
                raise ValueError(f"{path.name}: invalid thermal_sensation or got_wet for sample {idx}")
            if not all(isinstance(review[k], str) and review[k].strip() for k in ("reasoning", "wetness_details")):
                raise ValueError(f"{path.name}: missing review text for sample {idx}")
            if idx in labels and labels[idx] != review:
                raise ValueError(f"{path.name}: conflicting reviews for sample {idx}")
            labels[idx] = review
    expected_ids = set(range(1, 1001))
    missing = expected_ids - set(labels)
    if missing:
        raise ValueError(f"Missing {len(missing)} sample_ids (first few: {sorted(missing)[:10]})")
    return labels


def load_samples(merge_kit_path: Path, reviews_dir: Path) -> list[WalkSample]:
    with zipfile.ZipFile(merge_kit_path) as zf:
        source = json.loads(zf.read("source.json").decode("utf-8"))
        with zf.open("source.csv") as f:
            csv_by_id = {int(row["sample_id"]): row for row in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8"))}

    labels = load_validated_reviews(reviews_dir, source["batches"])
    samples: list[WalkSample] = []
    for walk in source["walks"]:
        sid = int(walk["sample_id"])
        csv_row = csv_by_id[sid]
        cid_raw = walk.get("comparison_id") or csv_row.get("comparison_id") or ""
        cid = str(cid_raw).strip() or None
        ckind = (walk.get("comparison_kind") or csv_row.get("comparison_kind") or "single").strip() or "single"
        sensitivity = str(walk["persona"]["thermal_sensitivity"]).strip()
        group_key = f"comp_{cid}" if cid is not None else f"single_{sid}"
        review = labels[sid]
        samples.append(
            WalkSample(
                sample_id=sid,
                group_key=group_key,
                comparison_id=cid,
                comparison_kind=ckind,
                thermal_sensitivity=sensitivity,
                raw=extract_raw_signals(walk),
                comfort_score=int(review["comfort_score"]),
                thermal_sensation=str(review["thermal_sensation"]),
            )
        )
    assert len(samples) == 1000, f"Expected 1000 walks, got {len(samples)}"
    return samples


# ---------------------------------------------------------------------------
# Leak-free Stratified Group Split by comparison_id (70 / 15 / 15)
# ---------------------------------------------------------------------------


def temp_band(temp_c: float) -> str:
    if temp_c < 5.0:
        return "cold"
    if temp_c < 15.0:
        return "cool"
    if temp_c < 24.0:
        return "mild"
    return "warm"


def stratified_group_split(
    samples: list[WalkSample],
    seed: int = SPLIT_SEED,
) -> tuple[list[WalkSample], list[WalkSample], list[WalkSample]]:
    groups: dict[str, list[WalkSample]] = defaultdict(list)
    for sample in samples:
        groups[sample.group_key].append(sample)

    strata: dict[tuple[str, str, str], list[str]] = defaultdict(list)
    for gkey, members in sorted(groups.items()):
        rep = members[0]
        stratum = (rep.comparison_kind, rep.thermal_sensitivity, temp_band(rep.raw.temp_c))
        strata[stratum].append(gkey)

    rng = random.Random(seed)
    train_keys: list[str] = []
    val_keys: list[str] = []
    test_keys: list[str] = []

    # Round-robin remainder assignment across strata keeps overall proportions close to 70/15/15.
    val_deficit = 0.0
    test_deficit = 0.0
    for stratum in sorted(strata):
        keys = strata[stratum][:]
        rng.shuffle(keys)
        n = len(keys)
        exact_val = 0.15 * n + val_deficit
        n_val = int(round(exact_val))
        n_val = max(0, min(n, n_val))
        val_deficit = exact_val - n_val

        remaining = n - n_val
        exact_test = 0.15 * n + test_deficit
        n_test = int(round(exact_test))
        n_test = max(0, min(remaining, n_test))
        test_deficit = exact_test - n_test

        val_keys.extend(keys[:n_val])
        test_keys.extend(keys[n_val : n_val + n_test])
        train_keys.extend(keys[n_val + n_test :])

    train_set = set(train_keys)
    val_set = set(val_keys)
    test_set = set(test_keys)
    assert train_set.isdisjoint(val_set)
    assert train_set.isdisjoint(test_set)
    assert val_set.isdisjoint(test_set)

    train = [s for s in samples if s.group_key in train_set]
    val = [s for s in samples if s.group_key in val_set]
    test = [s for s in samples if s.group_key in test_set]

    train_cids = {s.comparison_id for s in train if s.comparison_id is not None}
    val_cids = {s.comparison_id for s in val if s.comparison_id is not None}
    test_cids = {s.comparison_id for s in test if s.comparison_id is not None}
    assert train_cids.isdisjoint(val_cids), "comparison_id leaked between train and val"
    assert train_cids.isdisjoint(test_cids), "comparison_id leaked between train and test"
    assert val_cids.isdisjoint(test_cids), "comparison_id leaked between val and test"

    return train, val, test


# ---------------------------------------------------------------------------
# Thermal & Rating model fitting
# ---------------------------------------------------------------------------


def thermal_prior_sensation(raw: RawOutfitSignals) -> float:
    ideal = (
        THERMAL_PRIOR_IDEAL_INTERCEPT
        - THERMAL_PRIOR_IDEAL_SLOPE * raw.temp_c
        + (THERMAL_PRIOR_RAINY_IDEAL_BONUS if raw.is_rainy else 0.0)
    )
    return THERMAL_PRIOR_SENSATION_SCALE * (raw.total_warmth - ideal)


def thermal_probabilities(mu: float, tau: float, s: float = 1.0) -> tuple[float, float, float]:
    z_cold = (-tau - mu) / s
    z_warm = (tau - mu) / s
    cdf_cold = max(0.0, min(1.0, norm_cdf(z_cold)))
    cdf_warm = max(cdf_cold, min(1.0, norm_cdf(z_warm)))
    return cdf_cold, max(0.0, min(1.0, cdf_warm - cdf_cold)), max(0.0, min(1.0, 1.0 - cdf_warm))


def thermal_objective(
    weights: list[float],
    features_list: list[list[float]],
    samples: list[WalkSample],
    tau: float,
    reg_scale: float,
) -> float:
    nll = 0.0
    for x, sample in zip(features_list, samples):
        mu = thermal_prior_sensation(sample.raw) + dot(x, weights)
        p_cold, p_perf, p_warm = thermal_probabilities(mu, tau, s=1.0)
        p = {"too_cold": p_cold, "perfect": p_perf, "too_warm": p_warm}[sample.thermal_sensation]
        nll -= math.log(max(p, 1e-15))
    reg = 0.5 * reg_scale * sum((w * w) / v for w, v in zip(weights, THERMAL_PRIOR_VARIANCES))
    return nll + reg


def fit_thermal_map(
    features_list: list[list[float]],
    samples: list[WalkSample],
    tau: float,
    reg_scale: float,
    max_iters: int = 40,
) -> list[float]:
    """Exact Newton-Raphson MAP for the ordinal probit thermal model."""
    d = CORE_FEATURE_COUNT
    w = [0.0] * d
    for _ in range(max_iters):
        grad = [reg_scale * w[j] / THERMAL_PRIOR_VARIANCES[j] for j in range(d)]
        hess = [[0.0] * d for _ in range(d)]
        for j in range(d):
            hess[j][j] = reg_scale / THERMAL_PRIOR_VARIANCES[j]

        for x, sample in zip(features_list, samples):
            mu = thermal_prior_sensation(sample.raw) + dot(x, w)
            d1, d2 = truncated_normal_delta_moments(sample.thermal_sensation, mu, 1.0, tau)
            # Negative log-likelihood gradient wrt mu is -d1; Hessian wrt mu is +d2.
            for j in range(d):
                grad[j] -= d1 * x[j]
            if d2 > 0.0:
                for i in range(d):
                    xi_d2 = d2 * x[i]
                    for j in range(i, d):
                        hess[i][j] += xi_d2 * x[j]
        for i in range(d):
            for j in range(i):
                hess[i][j] = hess[j][i]

        step = solve_linear_system(hess, [-g for g in grad])
        if max(abs(s) for s in step) < 1e-9:
            break

        base_obj = thermal_objective(w, features_list, samples, tau, reg_scale)
        alpha = 1.0
        while alpha >= 1e-4:
            cand = [w[j] + alpha * step[j] for j in range(d)]
            if thermal_objective(cand, features_list, samples, tau, reg_scale) <= base_obj + 1e-12:
                w = cand
                break
            alpha *= 0.5
        else:
            break
    return w


def population_ideal_warmth(
    temp_c: float,
    is_rainy: bool,
    scaler: FeatureScaler,
    thermal_mean: list[float],
) -> float:
    """Mirror the app's warmth scan for a forecast under the fitted thermal model."""
    steps = 24
    step_size = (MAX_IDEAL_WARMTH - MIN_IDEAL_WARMTH) / steps
    best_warmth = MIN_IDEAL_WARMTH
    best_abs_sensation = math.inf
    previous_warmth = MIN_IDEAL_WARMTH
    previous_sensation = math.nan
    for i in range(steps + 1):
        warmth = MIN_IDEAL_WARMTH + i * step_size
        lower = min(scaler.warmth_lower_mean, warmth / 2.0)
        raw = RawOutfitSignals(
            temp_c=temp_c,
            is_rainy=is_rainy,
            warmth_upper=warmth - lower,
            warmth_lower=lower,
            warmth_head_and_feet=scaler.warmth_head_and_feet_mean,
            layer_count_upper=scaler.layer_count_upper_mean,
        )
        sensation = thermal_prior_sensation(raw) + dot(build_core_features(raw, scaler), thermal_mean)
        if i == 0 and sensation >= 0.0:
            return MIN_IDEAL_WARMTH
        if abs(sensation) < best_abs_sensation:
            best_warmth, best_abs_sensation = warmth, abs(sensation)
        if i > 0 and previous_sensation <= 0.0 <= sensation:
            delta = sensation - previous_sensation
            return previous_warmth - previous_sensation / delta * step_size if delta else warmth
        previous_warmth, previous_sensation = warmth, sensation
    return best_warmth


def legacy_ideal_warmth(raw: RawOutfitSignals) -> float:
    return max(1.0, min(5.0, 3.6 - 0.12 * raw.temp_c + (LEGACY_RAINY_BONUS if raw.is_rainy else 0.0)))


def legacy_rating_prior_prediction(raw: RawOutfitSignals) -> float:
    return max(1.0, min(5.0, 5.0 - abs(raw.total_warmth - legacy_ideal_warmth(raw))))


def fit_rating_map(
    features_list: list[list[float]],
    samples: list[WalkSample],
    reg_scale: float,
) -> list[float]:
    """Closed-form ridge fit on the direct 1–5 rating target."""
    d = CORE_FEATURE_COUNT
    inv_obs = 1.0 / RATING_OBSERVATION_VARIANCE
    a = [[0.0] * d for _ in range(d)]
    b = [0.0] * d
    for j in range(d):
        a[j][j] = reg_scale / RATING_PRIOR_VARIANCES[j]

    for x, sample in zip(features_list, samples):
        target = float(sample.comfort_score)
        for i in range(d):
            xi = x[i] * inv_obs
            b[i] += xi * target
            for j in range(i, d):
                a[i][j] += xi * x[j]
    for i in range(d):
        for j in range(i):
            a[i][j] = a[j][i]
    return solve_linear_system(a, b)


# ---------------------------------------------------------------------------
# Evaluation metrics
# ---------------------------------------------------------------------------


def evaluate_thermal(
    samples: list[WalkSample],
    scaler: FeatureScaler,
    thermal_mean: list[float],
    tau: float,
) -> dict[str, float]:
    log_loss = 0.0
    brier = 0.0
    correct = 0
    for s in samples:
        x = build_core_features(s.raw, scaler)
        mu = thermal_prior_sensation(s.raw) + dot(x, thermal_mean)
        p_cold, p_perf, p_warm = thermal_probabilities(mu, tau, s=1.0)
        probs = {"too_cold": p_cold, "perfect": p_perf, "too_warm": p_warm}
        log_loss -= math.log(max(probs[s.thermal_sensation], 1e-15))
        for k, p in probs.items():
            target = 1.0 if k == s.thermal_sensation else 0.0
            brier += (p - target) ** 2
        pred_label = max(probs, key=lambda k: probs[k])
        if pred_label == s.thermal_sensation:
            correct += 1
    n = len(samples)
    return {
        "log_loss": log_loss / n,
        "brier": brier / n,
        "accuracy": correct / n,
    }


def evaluate_rating(
    samples: list[WalkSample],
    scaler: FeatureScaler,
    rating_mean: list[float],
) -> dict[str, float]:
    abs_err = 0.0
    sq_err = 0.0
    legacy_abs = 0.0
    legacy_sq = 0.0
    for s in samples:
        x = build_core_features(s.raw, scaler)
        pred = max(1.0, min(5.0, dot(x, rating_mean)))
        err = pred - float(s.comfort_score)
        abs_err += abs(err)
        sq_err += err * err

        leg_pred = legacy_rating_prior_prediction(s.raw)
        leg_err = leg_pred - float(s.comfort_score)
        legacy_abs += abs(leg_err)
        legacy_sq += leg_err * leg_err
    n = len(samples)
    return {
        "mae": abs_err / n,
        "rmse": math.sqrt(sq_err / n),
        "legacy_mae": legacy_abs / n,
        "legacy_rmse": math.sqrt(legacy_sq / n),
    }


def evaluate_counterfactual_pairs(
    samples: list[WalkSample],
    scores: dict[int, float],
    kind: str,
) -> tuple[int, int, float]:
    """Pairwise directional concordance on counterfactual pairs with differing comfort_score."""
    by_cid: dict[str, list[WalkSample]] = defaultdict(list)
    for s in samples:
        if s.comparison_id is not None and s.comparison_kind == kind:
            by_cid[s.comparison_id].append(s)

    evaluated = 0
    concordant = 0
    for pair in by_cid.values():
        if len(pair) != 2:
            continue
        a, b = pair
        if a.comfort_score == b.comfort_score:
            continue
        evaluated += 1
        sa, sb = scores[a.sample_id], scores[b.sample_id]
        if (a.comfort_score > b.comfort_score and sa > sb) or (b.comfort_score > a.comfort_score and sb > sa):
            concordant += 1
    rate = (concordant / evaluated) if evaluated > 0 else float("nan")
    return concordant, evaluated, rate


def verify_holdout(
    samples: list[WalkSample],
    scaler: FeatureScaler,
    rating_mean: list[float],
    thermal_mean: list[float],
    tau: float,
) -> None:
    """Compare point estimates on the untouched split with both cold-start baselines."""
    verdict_index = {"too_cold": 0, "perfect": 1, "too_warm": 2}

    def population(raw: RawOutfitSignals) -> tuple[float, tuple[float, float, float], float]:
        x = build_core_features(raw, scaler)
        rating = dot(x, rating_mean)
        mu = thermal_prior_sensation(raw) + dot(x, thermal_mean)
        sensation = mu * COMFORT_VERDICT_BOUNDARY / tau
        comfort = math.exp(-0.5 * (sensation / COMFORT_THERMAL_SIGMA) ** 2)
        return max(1.0, min(5.0, rating)), thermal_probabilities(mu, tau), comfort

    def hand_tuned(raw: RawOutfitSignals) -> tuple[float, tuple[float, float, float], float]:
        mu = THERMAL_PRIOR_SENSATION_SCALE * (raw.total_warmth - legacy_ideal_warmth(raw))
        probabilities = thermal_probabilities(mu, 0.75)
        return legacy_rating_prior_prediction(raw), probabilities, probabilities[1]

    def report(
        name: str,
        predict: Callable[[RawOutfitSignals], tuple[float, tuple[float, float, float], float]],
    ) -> HoldoutMetrics:
        errors, losses, briers = [], [], []
        scores = {}
        for sample in samples:
            rating, probs, comfort = predict(sample.raw)
            actual = verdict_index[sample.thermal_sensation]
            errors.append(abs(rating - sample.comfort_score))
            losses.append(-math.log(max(probs[actual], 1e-15)))
            briers.append(sum((p - (i == actual)) ** 2 for i, p in enumerate(probs)))
            scores[sample.sample_id] = 0.45 * comfort + 0.55 * (rating - 1.0) / 4.0
        n = len(samples)
        mae = sum(errors) / n
        rmse = math.sqrt(sum(error**2 for error in errors) / n)
        loss = sum(losses) / n
        brier = sum(briers) / n
        one_c, one_n, one_rate = evaluate_counterfactual_pairs(samples, scores, "one_layer")
        rain_c, rain_n, rain_rate = evaluate_counterfactual_pairs(samples, scores, "precipitation")
        print(
            f"{name}: MAE={mae:.4f}, RMSE={rmse:.4f}, LogLoss={loss:.4f}, Brier={brier:.4f}, "
            f"one_layer={one_c}/{one_n} ({one_rate:.1%}), precipitation={rain_c}/{rain_n} ({rain_rate:.1%})"
        )
        return HoldoutMetrics(mae, loss, brier, one_rate)

    print("\n=== Untouched Test Split Metrics (Point Estimates) ===")
    prior = report("Population prior", population)
    legacy = report("Hand-tuned prior", hand_tuned)
    # FALLBACK ranks constructed outfits equally and has no rating or verdict predictor.
    # Use a neutral rating and uniform probabilities as an uninformative scoring baseline.
    fallback = report("Fallback (neutral proxy)", lambda _: (3.0, (1 / 3, 1 / 3, 1 / 3), 1 / 3))
    for label, baseline in (("hand-tuned prior", legacy), ("fallback proxy", fallback)):
        assert prior.mae < baseline.mae, f"Rating MAE did not improve over {label}"
        assert prior.log_loss < baseline.log_loss, f"Ordinal log loss did not improve over {label}"
        assert prior.brier < baseline.brier, f"Thermal Brier score did not improve over {label}"
        assert prior.one_layer_concordance > baseline.one_layer_concordance, f"One-layer concordance did not improve over {label}"


def format_kotlin_constants(
    scaler: FeatureScaler,
    rating_mean: list[float],
    thermal_mean: list[float],
    tau: float,
) -> str:
    # Fold the analytical thermal baseline into the fitted weights so ComfortModel can
    # evaluate a single dot product. Scale the ordinal threshold to the v3 verdict boundary.
    scale = THERMAL_PRIOR_SENSATION_SCALE
    thermal_weights = thermal_mean.copy()
    thermal_weights[0] += scale * (
        scaler.warmth_upper_mean + scaler.warmth_lower_mean - THERMAL_PRIOR_IDEAL_INTERCEPT
        + THERMAL_PRIOR_IDEAL_SLOPE * scaler.temp_c_mean
    )
    thermal_weights[1] += scale * THERMAL_PRIOR_IDEAL_SLOPE * scaler.temp_c_std
    thermal_weights[2] -= scale * THERMAL_PRIOR_RAINY_IDEAL_BONUS
    thermal_weights[3] += scale * scaler.warmth_upper_std
    thermal_weights[4] += scale * scaler.warmth_lower_std
    thermal_weights = [COMFORT_VERDICT_BOUNDARY / tau * weight for weight in thermal_weights]

    def fmt_array(values: list[float]) -> str:
        return ",\n        ".join(f"{v:.6f}" for v in values)

    return f"""// Generated by tools/default-dataset/fit_population_prior.py
val scaler: FeatureScaler =
    FeatureScaler(
        tempCMean = {scaler.temp_c_mean:.6f},
        tempCStd = {scaler.temp_c_std:.6f},
        warmthUpperMean = {scaler.warmth_upper_mean:.6f},
        warmthUpperStd = {scaler.warmth_upper_std:.6f},
        warmthLowerMean = {scaler.warmth_lower_mean:.6f},
        warmthLowerStd = {scaler.warmth_lower_std:.6f},
        warmthHeadAndFeetMean = {scaler.warmth_head_and_feet_mean:.6f},
        warmthHeadAndFeetStd = {scaler.warmth_head_and_feet_std:.6f},
        layerCountUpperMean = {scaler.layer_count_upper_mean:.6f},
        layerCountUpperStd = {scaler.layer_count_upper_std:.6f},
        totalWarmthMean = {scaler.total_warmth_mean:.6f},
        totalWarmthStd = {scaler.total_warmth_std:.6f},
    )

val ratingWeights: DoubleArray =
    doubleArrayOf(
        {fmt_array(rating_mean)},
    )

val thermalWeights: DoubleArray =
    doubleArrayOf(
        {fmt_array(thermal_weights)},
    )

"""


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--merge-kit", type=Path, required=True, help="Path to merge_kit.zip")
    parser.add_argument("--reviews-dir", type=Path, required=True, help="Directory with review batch *.json files")
    args = parser.parse_args()

    samples = load_samples(args.merge_kit, args.reviews_dir)
    train, val, test = stratified_group_split(samples, seed=SPLIT_SEED)

    train_groups = len({s.group_key for s in train})
    val_groups = len({s.group_key for s in val})
    test_groups = len({s.group_key for s in test})
    print(f"Loaded {len(samples)} validated walks ({train_groups + val_groups + test_groups} independent groups).")
    print(f"Split: train={len(train)} ({train_groups} groups), val={len(val)} ({val_groups} groups), test={len(test)} ({test_groups} groups)")

    scaler = fit_scaler(train)
    train_x = [build_core_features(s.raw, scaler) for s in train]

    # Select (tau, thermal_reg) on validation split by ordinal log loss + Brier score.
    best_thermal: tuple[float, float, float, list[float]] | None = None
    tau_grid = [round(0.45 + 0.05 * i, 2) for i in range(20)]
    reg_grid = [0.25, 0.5, 1.0, 2.0, 4.0, 8.0]
    for tau in tau_grid:
        for reg in reg_grid:
            w = fit_thermal_map(train_x, train, tau=tau, reg_scale=reg)
            metrics = evaluate_thermal(val, scaler, w, tau)
            score = metrics["log_loss"] + 0.5 * metrics["brier"]
            if best_thermal is None or score < best_thermal[0]:
                best_thermal = (score, tau, reg, w)

    assert best_thermal is not None
    _, best_tau, best_thermal_reg, thermal_mean = best_thermal
    print(f"\nSelected thermal prior on val: tau={best_tau:.2f}, reg_scale={best_thermal_reg}")

    # Select rating_reg on validation split by RMSE.
    best_rating: tuple[float, float, list[float]] | None = None
    for reg in [0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0]:
        w = fit_rating_map(train_x, train, reg_scale=reg)
        metrics = evaluate_rating(val, scaler, w)
        if best_rating is None or metrics["rmse"] < best_rating[0]:
            best_rating = (metrics["rmse"], reg, w)

    assert best_rating is not None
    _, best_rating_reg, rating_mean = best_rating
    print(f"Selected rating prior on val: reg_scale={best_rating_reg}")

    verify_holdout(test, scaler, rating_mean, thermal_mean, best_tau)

    print("\n=== Population Prior Ideal Warmth ===")
    for t in (-5.0, 0.0, 5.0, 10.0, 15.0, 20.0, 25.0, 30.0):
        w_dry = population_ideal_warmth(t, False, scaler, thermal_mean)
        w_rain = population_ideal_warmth(t, True, scaler, thermal_mean)
        print(f"  {t:5.1f} C -> dry={w_dry:.3f}, rainy={w_rain:.3f}")

    print("\n=== Kotlin Constants ===")
    print(format_kotlin_constants(scaler, rating_mean, thermal_mean, best_tau))


if __name__ == "__main__":
    main()
