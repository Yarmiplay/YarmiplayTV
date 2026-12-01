#!/usr/bin/env bash
# Rebuild codegraph/ from the working tree with the pinned graphifyy package.
# Structural extraction only: tree-sitter, no model, no community labels, no secrets.
#
#   python -m pip install --require-hashes -r scripts/graphify-requirements.txt
#   ./scripts/update-codegraph.sh
set -euo pipefail
cd "$(dirname "$0")/.."

export GRAPHIFY_BACKEND=none
export GRAPHIFY_OUT=codegraph
export GRAPHIFY_NO_TIPS=1
export GRAPHIFY_NO_CTA=1
export GRAPHIFY_FORCE=1
export GRAPHIFY_NO_BACKUP=1
# The HTML view is a browser picture of the graph, not the map agents read.
export GRAPHIFY_VIZ_NODE_LIMIT=0

# Backend "none" already refuses model calls. Dropping provider keys keeps a
# developer shell from satisfying an auto-detect check if a future release
# ignores the backend setting.
unset ANTHROPIC_API_KEY OPENAI_API_KEY GEMINI_API_KEY GOOGLE_API_KEY \
  GOOGLE_GENERATIVE_AI_API_KEY DEEPSEEK_API_KEY GROQ_API_KEY MISTRAL_API_KEY \
  OPENROUTER_API_KEY AZURE_OPENAI_API_KEY AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY \
  GRAPHIFY_API_KEY || true

if ! command -v graphify >/dev/null 2>&1; then
  echo "graphify is not on PATH. Install the pinned package:" >&2
  echo "  python -m pip install --require-hashes -r scripts/graphify-requirements.txt" >&2
  exit 1
fi

expected=$(sed -n 's/^graphifyy==\([0-9][0-9.]*\).*/\1/p' scripts/graphify-requirements.txt | head -1)
version_line=$(graphify --version 2>&1 || true)
case "$version_line" in
  *"$expected"*) ;;
  *)
    echo "expected graphifyy $expected, got: $version_line" >&2
    exit 1
    ;;
esac

# codegraph/ is excluded so a previous graph is not parsed as source.
graphify extract . --code-only --force --exclude codegraph
graphify cluster-only . --no-label --no-viz

test -s codegraph/graph.json
test -s codegraph/GRAPH_REPORT.md

# Incremental caches, machine-local paths, and the HTML view stay out of the commit.
rm -rf codegraph/cache codegraph/converted codegraph/.cache
rm -f codegraph/cost.json codegraph/manifest.json codegraph/graph.html codegraph/GRAPH_TREE.html
find codegraph -name '.*' -delete
find codegraph -name '*.bak' -delete
find codegraph -name '*~' -delete
