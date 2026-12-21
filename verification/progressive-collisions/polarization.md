# C7 local hull polarization regression evidence

The contact path must reach a powered hull, debit only the struck section and pass excess work to the material.
A failed transaction must publish nothing and return the field to its original balance. Simultaneous columns must
share a finite section reserve. Splitting the work across slices must leave the same available capacity.

## Red runs

Tests were added to the existing in-process server and contact fixtures. The following excerpts preserve the
observed JUnit failures on the original collision code at `2f64b9c56` and the follow-up regressions on `9a687a0a0`.
The test for 25 simultaneous columns used the measured sum of the section balances at the default 1,000 J per EU.

```text
HullDefenseIntegrationTest:polarizationCannotGateACrashAcrossTheWholeShip()
  expected: <Optional.empty> but was: <Optional[hull polarization]>
ContactDamageIntegrationTest:degradedEmitterLimitsAbsorptionAndADeadOrUnpoweredEmitterCannotSpendStoredCharge()
  expected: <22000> but was: <0>
ContactDamageIntegrationTest:simultaneousColumnsCannotOverdrawAnySectionOrRepeatAnAlreadySpentHit()
  expected: <125000> but was: <0>
ContactDamageIntegrationTest:overloadSpendsSectionOnceAndPassesTheRestToThePlateOrRollsBackBoth()
  expected: <4045000> but was: <4000000>
ContactDamageIntegrationTest:aFieldOnlyCommitConsumesExactlyTheLocalWorkOnceAndPausesRegeneration()
  expected: <2000> but was: <0>
ContactDamageIntegrationTest:splittingTheOfferCannotUnlockAnotherShareOfADamagedEmittersReserve()
  expected: <22000> but was: <27000>
ContactDamageIntegrationTest:helmNamesAFieldOnlyContactAndNamesHullWhenWorkCrossesTheField()
  expected: <FIELD> but was: <HULL>
```

The first implementation scaled the remaining charge after every slice. Two offers therefore made another 5,000 J
accessible through the same damaged emitter. Reserving a fixed inaccessible portion of capacity corrected this.

## Green run

The focused JUnit Platform run compiled the changed domain sources and fixtures against the local development
classes and baseline mod JAR. The command was `bash ../scratch/fields-all` from the repository, with the following
test classes. The scratch runner was local to the verification environment.

- `ContactDamageIntegrationTest`, `GroundCrashDriverIntegrationTest`, `ShipCrashDriverIntegrationTest`
- `ImpactReportTest`, `ContactCrushPlannerTest`, `ContactSliceCoordinatorTest`, `ContactEpisodeRestartTest`
- `PolarizationMathTest`, `MechanicalToGameEnergyTest`, `HullDefenseIntegrationTest`

```text
Test run finished after 22208 ms
[        11 containers found      ]
[         0 containers skipped    ]
[        11 containers started    ]
[         0 containers aborted    ]
[        11 containers successful ]
[         0 containers failed     ]
[       119 tests found           ]
[         0 tests skipped         ]
[       119 tests started         ]
[         0 tests aborted         ]
[       119 tests successful      ]
[         0 tests failed          ]
```

The spawned-Strake test uses the production field system in the fake-world harness. Contact tests cover power
loss, component removal between planning and commit, rollback after silent block commit refusal, fractional work,
overload, multiple columns, regeneration pause, dirty snapshot charge, and the Helm layer. This run does not
verify a live Minecraft refit, power loss in multiplayer, or crash consistency between the two on-disk stores.
