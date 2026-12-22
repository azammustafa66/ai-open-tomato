"""The summary checks must fail on a double assignment or a capacity overflow and pass on a clean run."""

from tomato_sim.checks import FinalOrder, Ledger, percentile, summarize

ORDER_A, ORDER_B = "order-a", "order-b"
RIDER_1, RIDER_2 = "rider-1", "rider-2"


def clean_ledger() -> Ledger:
    ledger = Ledger()
    for order in (ORDER_A, ORDER_B):
        ledger.placed(order, at=0.0)
    ledger.accepted(ORDER_A, RIDER_1, offer_id="offer-1", at=1.0)
    ledger.accepted(ORDER_B, RIDER_2, offer_id="offer-2", at=2.0)
    ledger.observed_load(RIDER_1, pending_offers=1, active_orders=1, capacity=2)
    ledger.delivered(ORDER_A, at=11.0)
    ledger.delivered(ORDER_B, at=12.0)
    return ledger


def delivered(order: str, rider: str) -> FinalOrder:
    return FinalOrder(order_id=order, status="DELIVERED", rider_id=rider)


CLEAN_FINAL = [delivered(ORDER_A, RIDER_1), delivered(ORDER_B, RIDER_2)]


def test_clean_run_passes_with_timings():
    summary = summarize(clean_ledger(), CLEAN_FINAL, total_seconds=12.0)
    assert summary.passed, summary.failures
    assert summary.double_assignments == 0
    assert summary.capacity_violations == 0
    assert summary.delivered == 2
    assert summary.to_assigned_p50 == 1.0
    assert summary.to_delivered_p95 == 12.0


def test_two_riders_accepting_the_same_order_is_a_double_assignment():
    ledger = clean_ledger()
    ledger.accepted(ORDER_A, RIDER_2, offer_id="offer-3", at=1.5)
    summary = summarize(ledger, CLEAN_FINAL, total_seconds=12.0)
    assert not summary.passed
    assert summary.double_assignments == 1


def test_the_same_offer_accepted_twice_is_a_double_assignment():
    ledger = clean_ledger()
    ledger.accepted(ORDER_A, RIDER_1, offer_id="offer-1", at=1.2)
    summary = summarize(ledger, CLEAN_FINAL, total_seconds=12.0)
    assert not summary.passed
    assert summary.double_assignments == 1


def test_final_rider_other_than_the_accepter_is_a_double_assignment():
    final = [delivered(ORDER_A, RIDER_2), delivered(ORDER_B, RIDER_2)]
    summary = summarize(clean_ledger(), final, total_seconds=12.0)
    assert not summary.passed
    assert summary.double_assignments == 1


def test_load_above_capacity_is_a_capacity_violation():
    ledger = clean_ledger()
    ledger.observed_load(RIDER_1, pending_offers=2, active_orders=1, capacity=2)
    summary = summarize(ledger, CLEAN_FINAL, total_seconds=12.0)
    assert not summary.passed
    assert summary.capacity_violations == 1
    assert summary.max_observed_load == 3


def test_load_at_capacity_is_fine():
    ledger = clean_ledger()
    ledger.observed_load(RIDER_1, pending_offers=1, active_orders=1, capacity=2)
    assert summarize(ledger, CLEAN_FINAL, total_seconds=12.0).passed


def test_an_order_not_delivered_fails_the_run():
    final = [delivered(ORDER_A, RIDER_1), FinalOrder(order_id=ORDER_B, status="PICKED_UP", rider_id=RIDER_2)]
    summary = summarize(clean_ledger(), final, total_seconds=12.0)
    assert not summary.passed
    assert summary.delivered == 1
    assert summary.not_delivered == [ORDER_B]


def test_an_order_whose_final_state_could_not_be_read_fails_the_run():
    summary = summarize(clean_ledger(), [delivered(ORDER_A, RIDER_1)], total_seconds=12.0)
    assert not summary.passed
    assert ORDER_B in summary.not_delivered


def test_an_error_recorded_during_the_run_fails_it():
    ledger = clean_ledger()
    ledger.error("restaurant accept failed: 500")
    summary = summarize(ledger, CLEAN_FINAL, total_seconds=12.0)
    assert not summary.passed
    assert "restaurant accept failed: 500" in summary.failures[-1]


def test_percentile_uses_nearest_rank():
    values = [float(v) for v in range(1, 101)]
    assert percentile(values, 50) == 50.0
    assert percentile(values, 95) == 95.0
    assert percentile([3.0], 95) == 3.0
    assert percentile([], 50) is None
