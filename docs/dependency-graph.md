# Version-aware dependency graph

Day 3 implementation, verified December 23, 2026. Ripple can import a selected fixture organization, resolve reusable-workflow calls to exact revisions, and find the workflows that depend on a chosen revision. The [Day 4 impact analyzer](impact-analysis.md) uses this evidence for compatibility analysis.

## Run the demo

From the repository root, run the fixture tests.

```bash
./mvnw -B -pl backend/platform -am -Dtest=GraphImporterTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The golden test imports the manifest, compares the graph and shortest paths to [independently specified results](../fixtures/expected/day3-graph.json), then prints the observed consumers. The isolated edge-case test prints unresolved call reasons. The full verification command is `./mvnw -B clean verify`.

## Source and graph data flow

1. `FixtureRepositorySource` loads [org-manifest.json](../fixtures/org-manifest.json) and exposes a `demoSelection()` of repository IDs and literal refs. Repository names are case-insensitive, and each source operation receives the selected scope.
2. `GraphImporter.importSnapshot(source, selection)` resolves each selected ref, then lists and reads workflow YAML at that exact commit. The default limits can be overridden with `GraphImportLimits`.
3. `WorkflowParser` builds immutable contracts, calls and diagnostics. Each `WorkflowDefinition` retains the parsed revision and a SHA-256 fingerprint of the source.
4. The importer expands each call in breadth-first order. A local call uses the caller's commit. Remote calls use the repository's canonical ID, declared path and ref. Tags take precedence over same-named branches, following [GitHub's reusable-workflow reference rules](https://docs.github.com/en/actions/how-tos/reuse-automations/reuse-workflows).
5. The importer caches ref observations, inventories and document results for the duration of one import. It returns a `GraphSnapshot` with an ID, observation time, parser and resolver versions, selected refs, observed repository metadata, immutable graph, and coverage diagnostics. Each ref observation also records its own time.
6. The pure Java `DependencyGraph` stores forward and reverse adjacency indexes. `graph.consumers(baseline, maxDepth)` walks the reverse index with BFS and returns direct calls, unique consumers and a deterministic shortest evidence path for each. It also reports depth truncation and per-repository counts. An iterative DFS records cycle evidence without recursively expanding paths.

Each graph node is identified by `(repository ID, workflow path, commit SHA)`. Each edge is identified by a caller revision and job ID. The edge carries the original `CallSite`, including declared destination, inputs, secrets, output use, locations and uncertainty. `CallEdge.target()` is populated for a loaded workflow; `referencedLocator()` can also preserve an exact destination whose source is missing or outside the expansion budget. Unresolved edges stay visible and do not enter the reverse index. The parser's diagnostics remain attached to each node.

The snapshot's `coverage()` counts selected and observed repositories, workflow revisions, resolved calls, unresolved reason codes, import diagnostics and parser errors and warnings. `partial()` indicates evidence limits or uncertainty. Cycles have their own diagnostic because a cycle can be observed completely.

## Eight-repository demo

All IDs and commits are synthetic. `ripple-demo/platform` contains the baseline (A) and candidate (B) versions of `build.yml`. The `v1` tag points to A, while `main` and `candidate` point to B. A same-named `v1` branch also points to B to exercise tag precedence.

| Repository | Workflow revision and relationship |
|---|---|
| platform | Two versions of the shared reusable build workflow, A and B |
| catalog-api | Calls `@v1`; omits the optional baseline Java version |
| payments-service | Calls `@v1`; supplies string Java version `21` |
| reporting-service | Calls `@v1`; supplies Java version and legacy-mode |
| customer-api | Calls `@v1`; supplies Java version and reads report-id |
| directory-service | Pins the exact A commit; omits Java version |
| integration-wrapper | Reusable intermediary calling `@v1`; omits Java version |
| notifications-service | Calls the integration wrapper at `@main` |

The golden graph contains **9 workflow revisions and 7 resolved call edges**. Six jobs call A directly (five symbolic tag references and one SHA pin). Notifications reaches A through Integration Wrapper. B has no consumers in the initial snapshot. The [impact report](impact-analysis.md) compares the contracts and classifies how a proposed change could affect these workflows.

The independent [graph-cases manifest](../fixtures/graph-cases/org-manifest.json) includes two wrapping workflows with a circular dependency and repeated calls to a shared revision, a diamond with equal-length paths, a dynamically typed input and inherited secrets, a pinned call to a revision discovered through expansion, an out-of-scope repository, a missing repository/ref/path, an inaccessible repository and a simulated rate limit. The tests move `v1` to B in a temporary fixture copy and verify the earlier snapshot and SHA pin remain on A.

## Bounds and unresolved evidence

| Default bound | Value |
|---|---:|
| Selected repositories | 200 |
| Distinct initial refs and attempted workflow documents | 1,000 each |
| Observed call edges | 5,000 |
| New source expansion beyond the scanned revisions | 20 hops |
| Aggregate accepted UTF-8 YAML source | 64 MiB |
| Import time budget | 30 seconds |
| Fixture manifest or individual YAML file | 1 MiB |
| Entries per workflow directory | 10,000 |

The importer checks time between bounded source operations and parsing. The local fixture adapter rejects filesystem traversal, symbolic links (including links across repositories), non-UTF-8 and oversized files. A missing or inaccessible resource has an explicit source status; exhausted import limits create diagnostics or unresolved edge reasons. Previously loaded nodes remain connected when another expansion reaches its depth limit. Reverse traversal has a separate caller-supplied depth limit and omits the selected target from its consumer list. Parallel jobs remain distinct direct call edges, and consumers are deduplicated by revision.

The importer is a Spring-managed Java service. Fixture mode requires no network or credentials. Durable snapshot storage is scheduled for Day 5, import and graph HTTP APIs for Day 6, and live GitHub discovery for Day 7.

Return to the [living architecture](architecture.html) or the [parser reference](workflow-parser.md).
