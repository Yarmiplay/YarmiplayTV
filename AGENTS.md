# Agent notes

## Code graph

`codegraph/graph.json` and `codegraph/GRAPH_REPORT.md` are a generated structural map of this repository. The official Graphify CLI (`graphifyy` on PyPI, command `graphify`) builds it with local tree-sitter parsing only: no model, no community labels, and no API key. [.github/workflows/code-graph.yml](.github/workflows/code-graph.yml) regenerates it from the released commit after every successful release and commits it to `main`. Rebuild the working tree locally with:

```powershell
python -m pip install --require-hashes -r scripts/graphify-requirements.txt
./scripts/update-codegraph.sh
```

The exact package version and its dependency hashes are in [scripts/graphify-requirements.txt](scripts/graphify-requirements.txt). See [docs/development.md](docs/development.md) for how the release job stays off the release path.

Use the graph to find communities, hubs, and call edges. Treat it as a map, not as a source of truth: confirm every edge against the current source before relying on it. The graph can lag uncommitted work, a call edge does not prove the arguments are right, and platform-specific code (Windows must not change Android behavior) still has to be read in the file it lives in.
