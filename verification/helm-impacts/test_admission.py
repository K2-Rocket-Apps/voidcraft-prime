import unittest
from admission import verify


def trace(initial=0, after=4, bodies='1/2', late=False):
    def frame(tick, cells):
        return (f'HELMTRACE {tick} ship crash #669: committed={cells} joulesA={cells} joulesB={cells} '
                f'cellsA={cells} cellsB={cells} ground crash #651: committed=1 joules=1 cells=1')
    return ['ASCENTTOUR KEY voidcraft.helm.forward pressed',
            'HELMSTEP 88 1 2 2 2 2000 p[x=0 y=0 z=0] v[x=0 y=0 z=0] v[x=0 y=0 z=48]',
            'HELMSTEP 88 2 2 2 2 2000 p[x=0 y=0 z=0] v[x=0 y=0 z=100] v[x=0 y=0 z=-10]',
            frame(9, initial), f'HELMHIT 88 MEASURED 100 bodies={bodies}',
            frame(10, initial if late else after), frame(11, initial if late else after), frame(29, after)]


class AdmissionTest(unittest.TestCase):
    def test_same_response_and_new_receipt(self):
        verify(trace(), 'pair', 90)

    def test_rejects_an_earlier_receipt(self):
        with self.assertRaises(SystemExit):
            verify(trace(initial=4), 'pair', 90)

    def test_rejects_delayed_damage(self):
        with self.assertRaises(SystemExit):
            verify(trace(late=True), 'pair', 90)

    def test_ground_witness_at_pair_callback_is_not_a_pair_strike(self):
        with self.assertRaises(SystemExit):
            verify(trace(bodies='2/ground'), 'pair', 90)

    def test_unidentified_witness_is_inconclusive(self):
        with self.assertRaises(SystemExit):
            verify(trace(bodies=''), 'pair', 90)

    def test_a_later_strike_cannot_hide_dropped_callbacks_during_approach(self):
        rows = trace()
        rows.insert(1, "HELMTRACE 8 {OVERRUN=125}")
        with self.assertRaises(SystemExit):
            verify(rows, 'pair', 90)

    def test_initial_world_creation_overrun_does_not_invalidate_an_intact_flight(self):
        verify(["HELMTRACE 2 {OVERRUN=9}"] + trace(), 'pair', 90)


def axial(first, last):
    rows = trace()
    for i, amount in ((5, first), (6, first), (7, last)):
        rows[i] = rows[i].replace('joulesA=4 joulesB=4', f'joulesA={amount} joulesB={amount}')
    return rows


class ImmediateReboundTest(unittest.TestCase):
    def test_one_paid_fitting_cannot_mask_most_work_after_rebound(self):
        with self.assertRaisesRegex(SystemExit, 'after rebound'):
            verify(axial(1, 1000), 'pair', 90)

    def test_majority_by_end_of_response_tick_survives_this_necessary_check(self):
        verify(axial(8, 10), 'pair', 90)

    def test_inconsistent_cumulative_work_is_not_temporal_evidence(self):
        with self.assertRaisesRegex(SystemExit, 'regressed'):
            verify(axial(12, 10), 'pair', 90)

    def test_a_later_tick_cannot_replace_missing_response_tick_counters(self):
        rows = axial(8, 10)
        rows[5] = rows[5].replace('joulesA=8', 'unreported')
        with self.assertRaisesRegex(SystemExit, 'missing response'):
            verify(rows, 'pair', 90)

    def test_target_motion_must_be_observed(self):
        rows = axial(8, 10)
        del rows[1]
        with self.assertRaisesRegex(SystemExit, 'missing pair'):
            verify(rows, 'pair', 90)


def vertical(pair_step=88, fall_step=101, target=True, stale=False):
    def frame(tick, ship, ground):
        return (f'HELMTRACE {tick} ship crash #669: committed={ship} joulesA={ship} joulesB={ship} '
                f'cellsA={ship} cellsB={ship} ground crash #651: committed={ground} joules={ground} cells={ground}')

    def step(callback, who, before, after, revision=2):
        return (f'HELMSTEP {callback} {who} 2 2 {revision} 2000 p[x=0 y=0 z=0] '
                f'v[x=0 y={before} z=0] v[x=0 y={after} z=0]')

    rows = ['ASCENTTOUR KEY voidcraft.helm.up pressed'] * 2
    rows.append('HELMCHANGE 1 1 1 2 [' + ', '.join(
        f'SetBlock[cell=cell({x}, 0, 0), type=voidcraft:hull_plate, facing=Optional.empty]'
        for x in range(5)) + ']')
    if target:
        rows.append(step(pair_step, 1, 10, 55, 4 if stale else 2))
    rows += [step(pair_step, 2, 77, 58), frame(9, 0, 0), f'HELMHIT {pair_step} MEASURED 67 bodies=1/2',
             frame(10, 2, 0), frame(11, 4, 0), step(fall_step, 1, -35, 1), frame(20, 4, 0),
             f'HELMHIT {fall_step} MEASURED 35 bodies=1/ground anchor=cell(0, 0, 0)', frame(21, 4, 2), frame(22, 4, 4)]
    return rows


class VerticalFlightTest(unittest.TestCase):
    def test_rebound_paid_by_a_severed_fitting_does_not_prove_a_hull_strike(self):
        rows = vertical()
        change = 'HELMCHANGE 3 1 2 3 [RemoveBlock[cell=cell(1, 0, 0)]]'
        rows.insert(-4, change)
        rows = [r.replace('101 1 2 2 2', '101 1 3 3 3') for r in rows]
        with self.assertRaisesRegex(SystemExit, 'fall.*disconnected'):
            verify(rows, 'vertical', 30)

    def test_a_breach_field_cannot_support_a_landing(self):
        rows = [r.replace('cell(1, 0, 0), type=voidcraft:hull_plate',
                          'cell(1, 0, 0), type=voidcraft:breach_field') for r in vertical()]
        with self.assertRaisesRegex(SystemExit, 'fall.*disconnected'):
            verify(rows, 'vertical', 30)

    def test_unrecorded_revision_cannot_certify_a_landing(self):
        rows = [r.replace('101 1 2 2 2', '101 1 3 3 3') for r in vertical()]
        with self.assertRaisesRegex(SystemExit, 'fall.*revision'):
            verify(rows, 'vertical', 30)

    def test_a_later_cut_does_not_rewrite_impact_support(self):
        rows = vertical() + ['HELMCHANGE 3 1 2 3 [RemoveBlock[cell=cell(1, 0, 0)]]']
        verify(rows, 'vertical', 30)

    def test_missing_contact_cell_is_not_proof(self):
        rows = [r.replace(' anchor=cell(0, 0, 0)', '') for r in vertical()]
        with self.assertRaisesRegex(SystemExit, 'fall.*anchor'):
            verify(rows, 'vertical', 30)

    def test_both_impacts_in_order(self):
        verify(vertical(), 'vertical', 30)

    def test_pre_strike_ground_contact_cannot_stand_in_for_the_fall(self):
        with self.assertRaisesRegex(SystemExit, 'fall must follow'):
            verify(vertical(fall_step=70), 'vertical', 30)

    def test_missing_upper_body_at_underside_response(self):
        with self.assertRaisesRegex(SystemExit, 'missing or ambiguous motion'):
            verify(vertical(target=False), 'vertical', 30)

    def test_stale_upper_body_even_if_totals_increase(self):
        with self.assertRaisesRegex(SystemExit, 'geometry changed'):
            verify(vertical(stale=True), 'vertical', 30)


class RevisionTest(unittest.TestCase):
    def test_stale_stationary_target_cannot_validate_a_ram(self):
        rows = trace()
        rows[1] = rows[1].replace('88 1 2 2 2', '88 1 2 2 4')
        with self.assertRaisesRegex(SystemExit, 'geometry changed for ship 1'):
            verify(rows, 'pair', 90)

    def test_zero_generation_is_unavailable_even_if_all_three_fields_match(self):
        rows = trace()
        rows[2] = rows[2].replace('88 2 2 2 2', '88 2 0 0 0')
        with self.assertRaisesRegex(SystemExit, 'invalid geometry revision'):
            verify(rows, 'pair', 90)

    def test_changed_mountain_ship_at_response_cannot_use_increasing_totals(self):
        rows = trace(bodies='2/ground')
        rows[2] = rows[2].replace('88 2 2 2 2', '88 2 57 58 58')
        rows[3] = rows[3].replace('committed=1 joules=1 cells=1', 'committed=0 joules=0 cells=0')
        with self.assertRaisesRegex(SystemExit, 'geometry changed'):
            verify(rows, 'mountain', 90)


def mountain(first, last):
    rows = trace(bodies='2/ground')
    for i, amount in ((3, 0), (5, first), (6, first), (7, last)):
        rows[i] = rows[i].replace('committed=1 joules=1 cells=1',
                                  f'committed={amount} joules={amount} cells={amount}')
    return rows


class MountainTimingTest(unittest.TestCase):
    def test_rock_reversal_with_almost_all_work_late_is_a_failure(self):
        with self.assertRaisesRegex(SystemExit, 'mountain work.*after rebound'):
            verify(mountain(181333336, 60060971672), 'mountain', 90)

    def test_credit_only_the_response_tick(self):
        rows = mountain(1, 100)
        rows[6] = rows[7].replace('HELMTRACE 29', 'HELMTRACE 11')
        with self.assertRaisesRegex(SystemExit, 'mountain work.*after rebound'):
            verify(rows, 'mountain', 90)

    def test_new_work_during_response_meets_only_the_timing_check(self):
        verify(mountain(8, 10), 'mountain', 90)

    def test_mountain_work_cannot_regress(self):
        with self.assertRaisesRegex(SystemExit, 'mountain work counters regressed'):
            verify(mountain(10, 9), 'mountain', 90)


def vertical_ledger(fall=101, spend=2, late=1):
    return vertical() + [
        'HELMENERGY 88 1 10 40 0 0 0 2 2 2 false 2000 2000',
        'HELMENERGY 88 2 90 20 0 0 0 2 2 2 false 2000 2000',
        'HELMBALANCE ce-1-1 88 9 1 2 4 0 0 4 0 {}',
        'HELMPAID ce-1-1 1 9 2 2 COMMITTED',
        f'HELMENERGY {fall} 1 50 1 0 0 0 2 2 2 false 2000 2000',
        f'HELMBALANCE ce-1-2 {fall} 20 1 ground {spend+late} 0 0 {spend+late} 0 ' + '{}',
        f'HELMPAID ce-1-2 1 20 {spend} 0 COMMITTED',
        f'HELMPAID ce-1-2 2 21 {late} 0 COMMITTED',
    ]


class ReceiptTimingTest(unittest.TestCase):
    def test_same_server_tick_cannot_hide_separation_before_opening_payment(self):
        for marker in ('HELMAPART ce-1-2 38624 6438 1.5621100294021286 3 false',
                       'HELMSEPARATED ce-1-2'):
            rows = vertical_ledger()
            rows.insert(-2, marker)
            with self.subTest(marker=marker), self.assertRaisesRegex(SystemExit, 'fall.*after separation'):
                verify(rows, 'vertical', 30)

    def test_only_confirmed_separation_of_the_same_episode_counts(self):
        rows = vertical_ledger()
        rows.insert(-2, 'HELMAPART ce-1-2 38618 6437 1.1470676945907679 2 false')
        rows.insert(-2, 'HELMAPART ce-1-9 38624 6438 1.5621100294021286 3 false')
        rows.insert(-1, 'HELMAPART ce-1-2 38624 6438 1.5621100294021286 3 false')
        verify(rows, 'vertical', 30)

    def test_a_balanced_partial_ledger_cannot_prove_final_damage(self):
        for outstanding in ('7 0', '0 7'):
            rows = vertical_ledger()
            rows[-3] = rows[-3].replace('ground 3 0 0 3', f'ground 10 {outstanding} 3')
            with self.subTest(outstanding=outstanding), self.assertRaisesRegex(SystemExit, 'fall.*unsettled'):
                verify(rows, 'vertical', 30)

    def test_a_final_release_can_settle_the_remaining_work(self):
        rows = vertical_ledger()
        rows[-3] = rows[-3].replace('ground 3 0 0 3', 'ground 10 7 0 3')
        rows.append('HELMBALANCE ce-1-2 101 22 1 ground 10 0 0 3 7 {RESISTED=7}')
        verify(rows, 'vertical', 30)

    def test_an_earlier_ground_episode_cannot_cover_a_different_impulse(self):
        with self.assertRaisesRegex(SystemExit, 'fall missing unique episode'):
            verify(vertical_ledger(fall=98), 'vertical', 30)

    def test_two_ticks_of_work_cannot_hide_a_reversal_before_most_fall_damage(self):
        with self.assertRaisesRegex(SystemExit, 'fall.*after rebound'):
            verify(vertical_ledger(spend=1, late=3), 'vertical', 30)

    def test_ledger_must_start_on_the_response_tick(self):
        rows = vertical_ledger()
        rows[-3] = rows[-3].replace('101 20 ', '101 19 ')
        with self.assertRaisesRegex(SystemExit, 'fall missing unique episode'):
            verify(rows, 'vertical', 30)

    def test_a_correctly_scoped_reversal_still_needs_a_stable_energy_sample(self):
        rows = vertical_ledger()
        del rows[-4]
        with self.assertRaisesRegex(SystemExit, 'fall lacks stable'):
            verify(rows, 'vertical', 30)

    def test_admission_accepts_complete_synchronized_receipts(self):
        verify(vertical_ledger(spend=3, late=1), 'vertical', 30)

    def test_unrelated_openings_cannot_stand_in_for_the_second_hull(self):
        rows = [r.replace('1 9 2 2 COMMITTED', '1 9 4 0 COMMITTED') for r in vertical_ledger()]
        with self.assertRaisesRegex(SystemExit, 'underside.*both hulls'):
            verify(rows, 'vertical', 30)

    def test_lower_hull_paid_five_ticks_later_does_not_count(self):
        rows = [r.replace('1 9 2 2 COMMITTED', '1 9 2 0 COMMITTED') for r in vertical_ledger()]
        rows.append('HELMPAID ce-1-1 2 14 0 2 COMMITTED')
        with self.assertRaisesRegex(SystemExit, 'underside.*both hulls'):
            verify(rows, 'vertical', 30)


class MountainCaptureTest(unittest.TestCase):
    def test_stale_capture_or_gap_cannot_be_replaced_by_a_later_hit(self):
        for marker in ('STEP_GAP=1', 'STALE_FRAME=32'):
            with self.subTest(marker=marker), self.assertRaisesRegex(SystemExit, marker):
                verify(mountain(8, 10)[:1] + ['HELMTRACE 8 {' + marker + '}'] + mountain(8, 10)[1:],
                       'mountain', 90)

    def test_loading_before_inputs_is_excluded(self):
        verify(['HELMTRACE 8 {STALE_FRAME=32, STEP_GAP=1}'] + mountain(8, 10), 'mountain', 90)

    def test_live_terrain_counter_requires_fresh_work_on_exposed_rock(self):
        for values in [(0, 0, 0, 0), (4, 4, 4, 10), (2, 5, 5, 4), (1, 2, None, 2)]:
            rows = mountain(8, 10)
            for i, v in zip((3, 5, 6, 7), values):
                if v is not None:
                    rows[i] += f' terrainJ={v}'
            with self.subTest(values=values), self.assertRaisesRegex(SystemExit, 'excavation'):
                verify(rows, 'mountain', 90, require_excavation=True)

    def test_response_excavation_and_operator_disabled_control(self):
        rows = mountain(8, 10)
        verify(rows, 'mountain', 90)
        for i, v in zip((3, 5, 6, 7), (2, 3, 3, 4)):
            rows[i] += f' terrainJ={v}'
        rows.insert(5, 'HELMEXCAVATION minecraft:stone 1')
        verify(rows, 'mountain', 90, require_excavation=True)

    def test_require_excavation_needs_paid_rock_on_the_response(self):
        for proof in ('', 'minecraft:oak_leaves 1', 'minecraft:oak_log 1', 'minecraft:snow_block 1',
                      'mod:stone 1', 'minecraft:stone 2', 'minecraft:stone 0'):
            rows = mountain(8, 10)
            for i, v in zip((3, 5, 6, 7), (2, 3, 3, 4)):
                rows[i] += f' terrainJ={v}'
            if proof:
                rows.insert(5, 'HELMEXCAVATION ' + proof)
            rows.append('HELMEXCAVATION minecraft:stone 1')
            with self.subTest(proof=proof), self.assertRaisesRegex(SystemExit, 'rock'):
                verify(rows, 'mountain', 90, require_excavation=True)


class RotatingContactTest(unittest.TestCase):
    def test_ridge_can_throw_the_contact_out_while_the_centre_keeps_moving_forward(self):
        rows = [r.replace('z=-10', 'z=6.68') for r in mountain(1, 100)]
        rows[4] += ' departure=18.0'
        with self.assertRaisesRegex(SystemExit, 'mountain work.*after rebound'):
            verify(rows, 'mountain', 90)

    def test_rotation_can_separate_a_pair_with_positive_axial_closure(self):
        rows = [r.replace('z=-10', 'z=52') for r in axial(1, 100)]
        rows[4] += ' departure=1.1'
        with self.assertRaisesRegex(SystemExit, 'pair work.*after rebound'):
            verify(rows, 'pair', 90)

    def test_one_lifting_corner_does_not_prove_the_whole_face_has_rebounded(self):
        rows = [r.replace('z=-10', 'z=52') for r in axial(1, 100)]
        rows[4] += ' departure=1.1'
        rows.append('HELMHIT 88 MEASURED 98 bodies=1/2 departure=-0.8')
        verify(rows, 'pair', 90)

    def test_falling_ship_can_lift_the_keel_while_its_centre_is_descending(self):
        rows = [r.replace('y=1 z=0', 'y=-6 z=0').replace('bodies=1/ground', 'bodies=1/ground departure=8.9')
                for r in vertical_ledger(spend=1, late=2)]
        with self.assertRaisesRegex(SystemExit, 'fall.*after rebound'):
            verify(rows, 'vertical', 30)

    def test_underside_must_pay_during_response_even_when_the_centre_keeps_rising(self):
        rows = [r.replace('bodies=1/2', 'bodies=1/2 departure=5')
                .replace('1 2 4 0 0 4 0', '1 2 9 0 0 9 0') for r in vertical_ledger()]
        rows.append('HELMPAID ce-1-1 2 10 5 0 COMMITTED')
        with self.assertRaisesRegex(SystemExit, 'underside.*after rebound'):
            verify(rows, 'vertical', 30)


class ShieldsDownTest(unittest.TestCase):
    def test_both_voidcraft_ship_keys_must_be_confirmed_before_pilot_thrust(self):
        ack = 'ASCENTTOUR reply overlay=false: collision shields ship={} up=false'
        a, b = ack.format(1), ack.format(2)
        verify([a, b] + trace(), 'pair', 90, require_shields_down=True)
        for prefix in ([], [a], [b], [a, a], [ack.format(6), ack.format(7)],
                       [a, b, a.replace('up=false', 'up=true')],
                       ['ASCENTTOUR command /voidcraftdev collide shields 1 off',
                        'ASCENTTOUR command /voidcraftdev collide shields 2 off']):
            with self.subTest(prefix=prefix), self.assertRaisesRegex(SystemExit, 'shields'):
                verify(prefix + trace() + [a, b], 'pair', 90, require_shields_down=True)

    def test_a_control_probe_is_not_a_straight_pair_flight(self):
        for action in ("615 X down true", "616 X up true", "650 S down false"):
            with self.subTest(action=action), self.assertRaisesRegex(SystemExit, "extra helm input"):
                verify(trace() + ["SUITCONTROL " + action], "pair", 90)
        verify(trace(), 'pair', 90)
        for event in ('HELM UP true at watch 172', 'HELM UP false at watch 172',
                      'KEY voidcraft.helm.up pressed', 'KEY voidcraft.helm.forward pressed',
                      'KEY voidcraft.helm.all_stop pressed', 'SLIDER click at 0.5 handled=true'):
            with self.subTest(event=event), self.assertRaisesRegex(SystemExit, 'extra helm input'):
                verify(trace() + ['ASCENTTOUR ' + event], 'pair', 90)

    def test_later_shield_activity_invalidates_the_flight(self):
        ack = 'ASCENTTOUR reply overlay=false: collision shields ship={} up=false'
        for log in ('kinetic shields #672: held=0 overloaded=2', 'kinetic shields #672: held=1 overloaded=0',
                    'collision shields ship=2 up=true'):
            rows = [ack.format(1), ack.format(2)] + trace() + ['ASCENTTOUR reply overlay=false: ' + log]
            with self.subTest(log=log), self.assertRaisesRegex(SystemExit, 'shields'):
                verify(rows, 'pair', 90, require_shields_down=True)


class FreePairTest(unittest.TestCase):
    def test_pad_height_and_location_follow_arena(self):
        def setup(y, z):
            return [f'[SPAWN] Arena: x=0 y=-59 z={z} (33 x 61 blocks, pads at y=-60; 15 chunks kept loaded)',
                    f'ASCENTTOUR command /fill -14 {y} {z - 22} 14 {y} {z + 34} minecraft:air replace minecraft:packed_ice',
                    'ASCENTTOUR reply overlay=false: Successfully filled 1653 block(s)']

        target = setup(-60, 78)
        ship = setup(-60, -1252)
        verify(target + ship + trace(), 'pair', 90, require_clear_pads=True)
        for bad in [setup(120, 78) + setup(120, -1252),
                    target + [ship[0], *setup(-60, -1260)[1:]],
                    target + [ship[0], ship[1], 'ASCENTTOUR reply overlay=false: No blocks were filled', ship[2]]]:
            with self.subTest(bad=bad), self.assertRaisesRegex(SystemExit, 'pad'):
                verify(bad + trace(), 'pair', 90, require_clear_pads=True)

    def test_both_entire_pads_must_be_removed_before_thrust_and_no_ground_hit_may_follow(self):
        ack = 'ASCENTTOUR reply overlay=false: Successfully filled 1653 block(s)'
        first = 'ASCENTTOUR command /fill -14 120 56 14 120 112 minecraft:air replace minecraft:packed_ice'
        second = first.replace(' 56 ', ' -1274 ').replace(' 112 ', ' -1218 ')
        setup = [first, ack, second, ack]
        verify(setup + trace(), 'pair', 90, require_clear_pads=True)
        for bad in ([], setup[:2], [first, ack, first, ack], [ack, ack], [first, ack, second],
                    [first, ack, second, ack.replace('1653', '1537')],
                    [first, ack, second.replace('-1218', '-1222'), ack]):
            with self.subTest(bad=bad), self.assertRaisesRegex(SystemExit, 'pad'):
                verify(bad + trace() + setup, 'pair', 90, require_clear_pads=True)
        with self.assertRaisesRegex(SystemExit, 'ground'):
            verify(setup + trace() + ['HELMHIT 76 MEASURED 9.26 bodies=2/ground'], 'pair', 90,
                   require_clear_pads=True)


class TerrainPaymentTest(unittest.TestCase):
    def rock(self, cost, tick=9, other=0):
        rows = mountain(8, 10)
        for i, value in zip((3, 5, 6, 7), (2, 3, 3, 4)):
            rows[i] += f' terrainJ={value}'
        rows.insert(5, 'HELMEXCAVATION minecraft:stone 1')
        rows.extend(['HELMENERGY 88 2 100 1 0 0 0 2 2 2 false 2000 2000',
                     f'HELMBALANCE ce-1-1 88 9 2 ground {8+cost} 0 0 {8+cost} 0 {{}}',
                     'HELMPAID ce-1-1 1 9 8 0 COMMITTED',
                     f'HELMPAID ce-1-1 2 {tick} 0 {cost} COMMITTED'])
        if other:
            rows.extend(['HELMBALANCE ce-2-1 87 9 1 ground 2 0 0 2 0 {}',
                         'HELMPAID ce-2-1 1 9 1 1 COMMITTED'])
        return rows

    def test_paid_rock_matches_the_strike_and_the_tick(self):
        verify(self.rock(1), 'mountain', 90, require_excavation=True)

    def test_unrelated_rock_cannot_certify_the_strike(self):
        for cost, tick, other in ((0, 9, 1), (1, 10, 0), (2, 9, 0), (0, 9, 0)):
            with self.subTest(cost=cost, tick=tick, other=other), self.assertRaisesRegex(SystemExit, 'rock payment'):
                verify(self.rock(cost, tick, other), 'mountain', 90, require_excavation=True)


class FrontReceiptTest(unittest.TestCase):
    def test_a_split_offer_cannot_hide_an_inconsistent_front(self):
        rows = vertical_ledger(spend=3, late=1) + ['HELMPAGE ce-1-1 9 LAYER_BOUNDARY LAYER_BOUNDARY']
        with self.assertRaisesRegex(SystemExit, 'front does not match paid slices'):
            verify(rows + ['HELMSPLIT ce-1-1 9 3 1 1 1 committed APPLIED'], 'vertical', 30)
        verify(rows + ['HELMSPLIT ce-1-1 9 2 2 1 1 committed APPLIED'], 'vertical', 30)
