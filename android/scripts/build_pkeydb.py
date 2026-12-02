#!/usr/bin/env python3
"""
Pre-compile the Rust project's `data/` directory (catalog.toml, manifest.toml,
and all pkeyconfig*.xrm-ms / .xml files) into a compact gzipped binary index
(`pkeydb.bin.gz`) for the Android app.

The parsing, priority ordering, deduplication, and merging logic matches
`src/core/pkeyconfig.rs`, `src/core/xml.rs`, and `src/core/database.rs`.
"""

from __future__ import annotations

import base64
import gzip
import html
import os
import re
import struct
import sys
import tomllib
from pathlib import Path


def decode_text(raw: bytes) -> str:
    if raw.startswith(b"\xff\xfe"):
        return raw[2:].decode("utf-16-le", errors="replace")
    if raw.startswith(b"\xfe\xff"):
        return raw[2:].decode("utf-16-be", errors="replace")
    if raw.startswith(b"\xef\xbb\xbf"):
        return raw[3:].decode("utf-8", errors="replace")
    return raw.decode("utf-8", errors="replace")


_PREFIX_RE = re.compile(r"<(/?)[A-Za-z0-9_.\-]+:")


def strip_prefixes(doc: str) -> str:
    return _PREFIX_RE.sub(r"<\1", doc)


def xml_elements(doc: str, tag: str) -> list[str]:
    open_tag = f"<{tag}>"
    close_tag = f"</{tag}>"
    out: list[str] = []
    pos = 0
    while True:
        start = doc.find(open_tag, pos)
        if start == -1:
            break
        start += len(open_tag)
        end = doc.find(close_tag, start)
        if end == -1:
            break
        out.append(doc[start:end])
        pos = end + len(close_tag)
    return out


def xml_element(doc: str, tag: str) -> str:
    open_tag = f"<{tag}>"
    close_tag = f"</{tag}>"
    start = doc.find(open_tag)
    if start == -1:
        return ""
    start += len(open_tag)
    end = doc.find(close_tag, start)
    if end == -1:
        return ""
    return doc[start:end]


def xml_text(doc: str, tag: str) -> str:
    val = xml_element(doc, tag).strip()
    return html.unescape(val) if val else ""


def normalize_guid(guid: str) -> str:
    g = guid.strip().lstrip("{").rstrip("}").lower()
    return f"{{{g}}}"


def parse_uint(s: str) -> int:
    try:
        v = int(s)
        return v if v >= 0 else 0
    except ValueError:
        return 0


def parse_pkeyconfig(path: Path) -> dict:
    doc = decode_text(path.read_bytes())
    marker = 'name="pkeyConfigData">'
    start = doc.find(marker)
    if start == -1:
        raise ValueError(f"pkeyConfigData not found in {path}")
    start += len(marker)
    end = doc.find("<", start)
    if end == -1:
        raise ValueError(f"unterminated pkeyConfigData in {path}")
    b64 = "".join(doc[start:end].split())
    inner_raw = base64.b64decode(b64)
    inner = strip_prefixes(decode_text(inner_raw))

    configs_sec = xml_element(inner, "Configurations")
    ranges_sec = xml_element(inner, "KeyRanges")
    pubkeys_sec = xml_element(inner, "PublicKeys")

    configurations = []
    for block in xml_elements(configs_sec, "Configuration"):
        configurations.append(
            {
                "act_config_id": normalize_guid(xml_text(block, "ActConfigId")),
                "ref_group_id": parse_uint(xml_text(block, "RefGroupId")),
                "edition_id": xml_text(block, "EditionId"),
                "description": xml_text(block, "ProductDescription"),
                "key_type": xml_text(block, "ProductKeyType"),
                "is_randomized": xml_text(block, "IsRandomized").lower() == "true",
            }
        )

    key_ranges = []
    for block in xml_elements(ranges_sec, "KeyRange"):
        key_ranges.append(
            {
                "ref_act_config_id": normalize_guid(xml_text(block, "RefActConfigId")),
                "part_number": xml_text(block, "PartNumber"),
                "eula_type": xml_text(block, "EulaType"),
                "is_valid": xml_text(block, "IsValid").lower() == "true",
                "start": parse_uint(xml_text(block, "Start")),
                "end": parse_uint(xml_text(block, "End")),
            }
        )

    public_keys = []
    for block in xml_elements(pubkeys_sec, "PublicKey"):
        public_keys.append(
            {
                "group_id": parse_uint(xml_text(block, "GroupId")),
                "algorithm": xml_text(block, "AlgorithmId"),
            }
        )

    return {
        "configurations": configurations,
        "key_ranges": key_ranges,
        "public_keys": public_keys,
    }


def write_str(buf: bytearray, s: str) -> None:
    encoded = s.encode("utf-8")
    buf.extend(struct.pack(">I", len(encoded)))
    buf.extend(encoded)


def build_db(data_dir: Path, out_path: Path) -> None:
    files: list[Path] = []
    for root, _, filenames in os.walk(data_dir):
        for fn in filenames:
            ext = Path(fn).suffix.lower()
            if ext in (".xrm-ms", ".xml"):
                files.append(Path(root) / fn)

    catalog_path = data_dir / "catalog.toml"
    catalog_products: list[dict] = []
    if catalog_path.exists():
        catalog_data = tomllib.loads(catalog_path.read_text(encoding="utf-8"))
        catalog_products = catalog_data.get("product", [])

    catalog_index = {p["dir"]: (i, p["name"], p["category"]) for i, p in enumerate(catalog_products)}

    manifest_path = data_dir / "manifest.toml"
    catalog_version = 0
    if manifest_path.exists():
        manifest_data = tomllib.loads(manifest_path.read_text(encoding="utf-8"))
        catalog_version = int(manifest_data.get("version", 0))

    ranked_sources = []
    for path in files:
        rel = path.relative_to(data_dir).as_posix()
        parent = rel.rsplit("/", 1)[0] if "/" in rel else ""
        if parent in catalog_index:
            rank, product, category = catalog_index[parent]
        else:
            rank, product, category = (10**9, parent, "Other")
        ranked_sources.append((rank, len(rel), rel, path, product, category))

    ranked_sources.sort(key=lambda x: (x[0], x[1], x[2]))

    sources = [
        {"name": rel, "product": product, "category": category, "path": path}
        for _, _, rel, path, product, category in ranked_sources
    ]

    groups: dict[int, list[dict]] = {}
    by_act_config: dict[str, tuple[int, int]] = {}
    algorithms: dict[int, str] = {}
    errors: list[str] = []

    for src_idx, src in enumerate(sources):
        try:
            cfg = parse_pkeyconfig(src["path"])
        except Exception as exc:
            errors.append(f"{src['name']}: {exc}")
            continue

        ranges_by_act: dict[str, list[dict]] = {}
        for r in cfg["key_ranges"]:
            ranges_by_act.setdefault(r["ref_act_config_id"], []).append(r)

        for pk in cfg["public_keys"]:
            algorithms.setdefault(pk["group_id"], pk["algorithm"])

        for config in cfg["configurations"]:
            act_id = config["act_config_id"]
            own = ranges_by_act.pop(act_id, [])
            if act_id in by_act_config:
                grp_id, entry_idx = by_act_config[act_id]
                entry = groups[grp_id][entry_idx]
                if src_idx not in entry["sources"]:
                    entry["sources"].append(src_idx)
                existing_pairs = entry["_range_pairs"]
                for r in own:
                    pair = (r["start"], r["end"])
                    if pair not in existing_pairs:
                        existing_pairs.add(pair)
                        entry["ranges"].append(r)
                continue

            grp_id = config["ref_group_id"]
            grp_list = groups.setdefault(grp_id, [])
            by_act_config[act_id] = (grp_id, len(grp_list))
            grp_list.append(
                {
                    "config": config,
                    "ranges": list(own),
                    "_range_pairs": {(r["start"], r["end"]) for r in own},
                    "sources": [src_idx],
                }
            )

    buf = bytearray()
    buf.extend(b"PKDB")
    buf.extend(struct.pack(">III", 1, catalog_version, len(sources)))
    for src in sources:
        write_str(buf, src["name"])
        write_str(buf, src["product"])
        write_str(buf, src["category"])

    buf.extend(struct.pack(">I", len(algorithms)))
    for grp_id, alg in sorted(algorithms.items()):
        buf.extend(struct.pack(">I", grp_id))
        write_str(buf, alg)

    buf.extend(struct.pack(">I", len(groups)))
    for grp_id, entries in sorted(groups.items()):
        buf.extend(struct.pack(">II", grp_id, len(entries)))
        for entry in entries:
            c = entry["config"]
            write_str(buf, c["act_config_id"])
            buf.extend(struct.pack(">I", c["ref_group_id"]))
            write_str(buf, c["edition_id"])
            write_str(buf, c["description"])
            write_str(buf, c["key_type"])
            buf.extend(struct.pack(">BII", 1 if c["is_randomized"] else 0, entry["sources"][0], len(entry["ranges"])))
            for r in entry["ranges"]:
                write_str(buf, r["part_number"])
                write_str(buf, r["eula_type"])
                buf.extend(struct.pack(">BII", 1 if r["is_valid"] else 0, r["start"], r["end"]))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(buf)

    print(
        f"Built {out_path} ({out_path.stat().st_size:,} bytes)\n"
        f"  catalog_version = {catalog_version}\n"
        f"  files           = {len(sources)}\n"
        f"  groups          = {len(groups)}\n"
        f"  configurations  = {len(by_act_config)}\n"
        f"  errors          = {len(errors)}"
    )
    if errors:
        for e in errors:
            print(f"  WARN: {e}", file=sys.stderr)


if __name__ == "__main__":
    repo_root = Path(__file__).resolve().parents[2]
    data_dir = repo_root / "data"
    out_path = repo_root / "android" / "app" / "src" / "main" / "assets" / "pkeydb.pkdb"
    build_db(data_dir, out_path)
