#!/usr/bin/env bash
#
# Migrate IntelliConnect knowledge base & knowledge graph vectors from ChromaDB to Qdrant.
#
# Reads all points (embeddings, documents, metadatas) from a ChromaDB collection
# (default: knowledge_chat, which stores both knowledge base document chunks with
# productId/fileName and knowledge graph node embeddings with kgProductId/kgNodeId),
# creates the target Qdrant collection and keyword payload indexes if needed, and
# upserts all points idempotently with deterministic UUIDs.
#
# Examples:
#   ./scripts/migrate-chroma-to-qdrant.sh --dry-run
#   ./scripts/migrate-chroma-to-qdrant.sh \
#     --chroma-url http://127.0.0.1:8000 \
#     --qdrant-url http://127.0.0.1:6333 \
#     --collection-name knowledge_chat \
#     --batch-size 100

set -euo pipefail

if ! command -v python3 >/dev/null 2>&1; then
  echo "Error: python3 is required to run this migration script." >&2
  exit 1
fi

exec python3 - "$@" <<'PYEOF'
import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid


def deterministic_uuid(raw_id: str) -> str:
    """Return a deterministic UUID matching scripts/migrate-chroma-to-qdrant.ps1."""
    try:
        return str(uuid.UUID(raw_id))
    except ValueError:
        digest = hashlib.md5(f"intelliconnect:{raw_id}".encode("utf-8")).digest()
        # Match .NET [Guid]::new(byte[]) mixed-endian byte layout for cross-platform idempotency.
        return str(uuid.UUID(bytes_le=digest))


def http_json(method: str, url: str, body=None, headers=None, timeout: int = 60):
    req_headers = dict(headers or {})
    data = None
    if body is not None:
        data = json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        req_headers.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as exc:
        err_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code} {method} {url}: {err_body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"Request failed {method} {url}: {exc.reason}") from exc


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        prog="migrate-chroma-to-qdrant.sh",
        description="Migrate IntelliConnect knowledge base & knowledge graph vectors from ChromaDB to Qdrant.",
    )
    parser.add_argument(
        "--chroma-url",
        default="http://127.0.0.1:8000",
        help="ChromaDB REST base URL (default: http://127.0.0.1:8000)",
    )
    parser.add_argument(
        "--qdrant-url",
        default="http://127.0.0.1:6333",
        help="Qdrant REST base URL (default: http://127.0.0.1:6333)",
    )
    parser.add_argument(
        "--qdrant-api-key",
        default=os.environ.get("QDRANT_API_KEY", ""),
        help="Qdrant API key when authentication is enabled (default: $QDRANT_API_KEY or empty)",
    )
    parser.add_argument(
        "--collection-name",
        default="knowledge_chat",
        help="Collection name in ChromaDB and Qdrant (default: knowledge_chat)",
    )
    parser.add_argument(
        "--payload-text-key",
        default="text_segment",
        help="Qdrant payload key for document text (default: text_segment)",
    )
    parser.add_argument(
        "--batch-size",
        type=int,
        default=100,
        help="Number of vectors to migrate per batch (default: 100)",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Inspect counts and categories without writing to Qdrant",
    )
    args = parser.parse_args()
    if args.batch_size <= 0:
        parser.error("--batch-size must be a positive integer")
    return args


def main() -> int:
    args = parse_args()
    chroma_url = args.chroma_url.rstrip("/")
    qdrant_url = args.qdrant_url.rstrip("/")
    collection_name = args.collection_name
    encoded_collection = urllib.parse.quote(collection_name, safe="")
    payload_text_key = args.payload_text_key
    batch_size = args.batch_size
    dry_run = args.dry_run

    qdrant_headers = {"Content-Type": "application/json"}
    if args.qdrant_api_key.strip():
        qdrant_headers["api-key"] = args.qdrant_api_key.strip()

    print(f"[1/5] Checking ChromaDB collection '{collection_name}' at {chroma_url} ...")
    _, collections = http_json("GET", f"{chroma_url}/api/v1/collections")
    target_col = next(
        (c for c in (collections or []) if isinstance(c, dict) and c.get("name") == collection_name),
        None,
    )
    if not target_col:
        print(f"Error: ChromaDB collection '{collection_name}' not found at {chroma_url}", file=sys.stderr)
        return 1

    chroma_col_id = target_col["id"]
    _, total_count_raw = http_json("GET", f"{chroma_url}/api/v1/collections/{chroma_col_id}/count")
    total_count = int(total_count_raw)
    print(f"      Found collection id={chroma_col_id}, total vectors={total_count}")

    if total_count == 0:
        print("Nothing to migrate (count=0).")
        return 0

    # Peek 1 item to detect vector dimension
    _, peek = http_json(
        "POST",
        f"{chroma_url}/api/v1/collections/{chroma_col_id}/get",
        body={"limit": 1, "offset": 0, "include": ["embeddings", "metadatas", "documents"]},
    )
    embeddings = (peek or {}).get("embeddings") or []
    if not embeddings or not embeddings[0]:
        print(
            f"Error: Failed to read vector dimension from ChromaDB collection '{collection_name}'",
            file=sys.stderr,
        )
        return 1
    vector_size = len(embeddings[0])
    print(f"      Detected vector dimension={vector_size}")

    print(f"[2/5] Preparing Qdrant collection '{collection_name}' at {qdrant_url} ...")
    collection_exists = False
    check_req = urllib.request.Request(
        f"{qdrant_url}/collections/{encoded_collection}",
        headers=qdrant_headers,
        method="GET",
    )
    try:
        with urllib.request.urlopen(check_req, timeout=30):
            collection_exists = True
            print(f"      Qdrant collection '{collection_name}' already exists.")
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            print(f"      Qdrant collection '{collection_name}' does not exist yet.")
        else:
            err_body = exc.read().decode("utf-8", errors="replace")
            raise RuntimeError(
                f"HTTP {exc.code} GET {qdrant_url}/collections/{encoded_collection}: {err_body}"
            ) from exc

    if not dry_run:
        if not collection_exists:
            http_json(
                "PUT",
                f"{qdrant_url}/collections/{encoded_collection}",
                body={"vectors": {"size": vector_size, "distance": "Cosine"}},
                headers=qdrant_headers,
            )
            print(
                f"      Created Qdrant collection '{collection_name}' (size={vector_size}, distance=Cosine)."
            )

        print("[3/5] Ensuring keyword payload indexes (productId, fileName, kgProductId, kgNodeId) ...")
        for field in ("productId", "fileName", "kgProductId", "kgNodeId"):
            http_json(
                "PUT",
                f"{qdrant_url}/collections/{encoded_collection}/index?wait=true",
                body={"field_name": field, "field_schema": "keyword"},
                headers=qdrant_headers,
            )
    else:
        print("[3/5] DryRun enabled: skipping Qdrant collection/index creation.")

    print(f"[4/5] Migrating vectors in batches of {batch_size} ...")
    offset = 0
    migrated = 0
    kb_chunks = 0
    kg_nodes = 0
    other_items = 0

    while offset < total_count:
        _, batch = http_json(
            "POST",
            f"{chroma_url}/api/v1/collections/{chroma_col_id}/get",
            body={
                "limit": batch_size,
                "offset": offset,
                "include": ["embeddings", "documents", "metadatas"],
            },
        )
        ids = (batch or {}).get("ids") or []
        if not ids:
            break

        batch_embeddings = (batch or {}).get("embeddings") or []
        batch_documents = (batch or {}).get("documents") or []
        batch_metadatas = (batch or {}).get("metadatas") or []

        points = []
        for idx, raw_id in enumerate(ids):
            point_id = deterministic_uuid(str(raw_id))
            vector = batch_embeddings[idx]
            doc = batch_documents[idx] if idx < len(batch_documents) else ""
            meta = batch_metadatas[idx] if idx < len(batch_metadatas) else None

            payload = {}
            if doc is not None:
                payload[payload_text_key] = str(doc)

            is_kg = False
            is_kb = False
            if isinstance(meta, dict):
                for key, val in meta.items():
                    if val is not None:
                        payload[key] = str(val)
                        if key in ("kgNodeId", "kgProductId"):
                            is_kg = True
                        if key in ("fileName", "productId"):
                            is_kb = True

            if is_kg:
                kg_nodes += 1
            elif is_kb:
                kb_chunks += 1
            else:
                other_items += 1

            points.append({"id": point_id, "vector": vector, "payload": payload})

        if not dry_run:
            http_json(
                "PUT",
                f"{qdrant_url}/collections/{encoded_collection}/points?wait=true",
                body={"points": points},
                headers=qdrant_headers,
                timeout=120,
            )

        migrated += len(ids)
        offset += len(ids)
        print(
            f"      Progress: {migrated}/{total_count} "
            f"(KB chunks={kb_chunks}, KG nodes={kg_nodes}, other={other_items})"
        )

    print("[5/5] Verifying migration...")
    if dry_run:
        print(
            f"DryRun complete! Would migrate {migrated} points "
            f"(KB chunks={kb_chunks}, KG nodes={kg_nodes}, other={other_items})."
        )
        return 0

    _, qdrant_info = http_json(
        "GET",
        f"{qdrant_url}/collections/{encoded_collection}",
        headers=qdrant_headers,
    )
    qdrant_count = int(((qdrant_info or {}).get("result") or {}).get("points_count") or 0)
    print("============================================================")
    print("Migration finished!")
    print(f"  ChromaDB count : {total_count}")
    print(
        f"  Migrated total : {migrated} "
        f"(KB chunks={kb_chunks}, KG nodes={kg_nodes}, other={other_items})"
    )
    print(f"  Qdrant count   : {qdrant_count}")
    print("============================================================")
    if qdrant_count < total_count:
        print(
            f"Warning: Qdrant point count ({qdrant_count}) is less than "
            f"ChromaDB count ({total_count}). Please inspect.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        sys.exit(1)
PYEOF
