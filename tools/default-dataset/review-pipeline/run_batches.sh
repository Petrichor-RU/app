#!/usr/bin/env bash
# Parallel batch runner with skip-if-valid resume.
#
# Usage:
#   REVIEW_CMD='your-llm-cli' ./run_batches.sh <work_dir> [parallelism]
#
# Expects:
#   <work_dir>/source.json
#   <work_dir>/prompts/batch_*.txt
# Writes validated JSON responses to:
#   <work_dir>/jsons/<batch_id>.json
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: REVIEW_CMD='<cmd>' $0 <work_dir> [parallelism]" >&2
  exit 1
fi

WORK_DIR="$1"
PARALLELISM="${2:-4}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOURCE_JSON="$WORK_DIR/source.json"
PROMPTS_DIR="$WORK_DIR/prompts"
JSONS_DIR="$WORK_DIR/jsons"
LOGS_DIR="$WORK_DIR/logs"

if [[ -z "${REVIEW_CMD:-}" ]]; then
  echo "Set REVIEW_CMD to a command that reads a prompt on stdin and writes JSON on stdout." >&2
  exit 1
fi

mkdir -p "$JSONS_DIR" "$LOGS_DIR"

process_prompt() {
  local prompt_file="$1"
  local base
  base="$(basename "$prompt_file" .txt)"
  local batch_id="${base#batch_}"
  local out_file="$JSONS_DIR/${batch_id}.json"
  local log_file="$LOGS_DIR/${batch_id}.log"

  if [[ -f "$out_file" ]] && python3 "$SCRIPT_DIR/validate_batch.py" --source "$SOURCE_JSON" "$out_file" >/dev/null 2>&1; then
    echo "[skip] $batch_id (already valid)"
    return 0
  fi

  echo "[run]  $batch_id"
  local tmp_file="${out_file}.tmp"
  if bash -c "$REVIEW_CMD" < "$prompt_file" > "$tmp_file" 2> "$log_file"; then
    if python3 "$SCRIPT_DIR/validate_batch.py" --source "$SOURCE_JSON" --normalise "$tmp_file" >> "$log_file" 2>&1; then
      mv "$tmp_file" "$out_file"
      echo "[ok]   $batch_id"
      return 0
    fi
  fi
  rm -f "$tmp_file"
  echo "[fail] $batch_id (see $log_file)" >&2
  return 1
}

export -f process_prompt
export SCRIPT_DIR SOURCE_JSON JSONS_DIR LOGS_DIR REVIEW_CMD

set +e
find "$PROMPTS_DIR" -maxdepth 1 -name 'batch_*.txt' | sort | xargs -P "$PARALLELISM" -I {} bash -c 'process_prompt "$@"' _ {}
run_status=$?
set -e

total_prompts="$(find "$PROMPTS_DIR" -maxdepth 1 -name 'batch_*.txt' | wc -l | tr -d ' ')"
completed_jsons="$(find "$JSONS_DIR" -maxdepth 1 -name '*.json' | wc -l | tr -d ' ')"
echo "Summary: ${completed_jsons}/${total_prompts} batch JSON files present in ${JSONS_DIR}."
if [[ "$run_status" -ne 0 ]]; then
  echo "Some batches failed — re-run the same command to retry only the remaining batches." >&2
  exit "$run_status"
fi
