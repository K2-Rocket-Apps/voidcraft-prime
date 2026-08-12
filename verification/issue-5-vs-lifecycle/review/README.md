# Issue #5 review record

Issue #5 carries the `review:cross-model` label, so its definition of done
requires an independent review by a model other than the one that wrote the
change, and
[`AGENTS.md`](../../../AGENTS.md) requires the disposition of every finding to be
visible rather than asserted.

| File | What it is |
|---|---|
| `cross-model-audit.md` | the independent audit by a different model, verbatim |
| `pre-merge-review.md` | the independent code reviews, verbatim |
| `code-review.md` | the author's own adversarial probes, with the commands to reproduce them |
| `disposition.md` | every finding, what was done about it, and where |

Reports here are quoted as they were returned, including anything they got
wrong. Where a finding was rejected, `disposition.md` says why; a review whose
disagreements were quietly deleted would not be evidence of anything.
