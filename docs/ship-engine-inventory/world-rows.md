# World checks for the ship engine

[The board](world-rows.tsv) follows all 135 cases in section 6 of the world audit. Each row names the
responsible phases, its first required run, the rig, the tests, the deliberately introduced defect, the
current status and the scenario. Multiple tests in a row must all run. The test names are planned identifiers
until the checks have run on their rig. A test that exists under another name needs a matching board entry.

| Scope | Required rows | When to check |
|---|---:|---|
| `run1` | 121 | First Phase 6 world run |
| `run2` | 130 | Second Phase 6 world run |
| `p7` | 131 | Distant light at night |
| `p8` | 132 | Conversion leftovers |
| `p9` | 134 | Sky and ground on ascent and descent |
| `p10` | 135 | Crossings into a neighbouring region |

The five later cases have proposed rig and defect assignments from their phase plans. They remain outside
both Phase 6 runs. All rows start open. Mark a row done only when all its tests have evidence.

## Running the check

`./gradlew checkWorldRows` runs the checker tests and validates the full list. The ordinary build requires
evidence for every row marked done. Use a cumulative stage to require every case due by then, even if a row
is still open.

```sh
python3 -B -m unittest discover -s scripts -p test_world_rows.py -v
python3 -B scripts/world_rows.py
python3 -B scripts/world_rows.py --through run1
python3 -B scripts/world_rows.py --through run2
```

## Recording a run

Each rig calls `world_rows.write_report(folder, rig, commit, results)` once with all its results, including
skips and failures. Supply the full Git commit of the build under test. Keep each rig's JSON file under
`build/reports/world-rows` or pass the collected directory with `--reports`. The rig names are `build`,
`server` (dedicated), `two-clients`, `graphics` (real graphics card) and `r710`. A report for another commit
fails the check. Replace stale reports by running the rig again.

A result carries the board's `row`, one exact `test` name, the `defect` text, and the outcomes `normal` and
`planted`. The normal case must have passed and the corresponding test must have failed when the specified
defect was introduced. A rig must distinguish a failed assertion from an infrastructure error or a skipped
test. For photographs, retain the comparison and the verdict from the checker or reviewer with the run.

The board validates the reports. It cannot take a screenshot, perform the comparison or establish whether
a game server actually ran. Keep the original logs and recordings with the build for review.
