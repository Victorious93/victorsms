"""Edge cases for the phone trial sampler. Pure text parsing: no adb, no phone, no network."""
import pytest

from .phone_trial import snapshot, summarize

BATTERY = "USB powered: false\nstatus: 3\nCharge counter: 12345\ntemperature: 305\nlevel: 80"
MEMORY = "TOTAL PSS: 456 TOTAL RSS: 999"


def test_a_phone_on_ac_or_wireless_power_is_refused():
    for powered in ("AC powered: true", "Wireless powered: true", "Dock powered: true"):
        with pytest.raises(ValueError):
            snapshot(BATTERY + "\n" + powered, MEMORY)


def test_a_charging_or_full_status_is_refused_even_with_usb_off():
    for status in ("2", "4", "5"):
        with pytest.raises(ValueError):
            snapshot(BATTERY.replace("status: 3", "status: " + status), MEMORY)


def test_missing_usb_line_or_status_line_is_refused():
    with pytest.raises(ValueError):
        snapshot(BATTERY.replace("USB powered: false\n", ""), MEMORY)
    with pytest.raises(ValueError):
        snapshot(BATTERY.replace("status: 3\n", ""), MEMORY)


def test_memory_output_without_a_total_pss_is_refused():
    for memory in ("", "No process found for: com.example.chat", "TOTAL RSS: 999"):
        with pytest.raises(ValueError):
            snapshot(BATTERY, memory)


def test_missing_optional_fields_become_none_not_zero():
    sample = snapshot("USB powered: false\nstatus: 3", MEMORY)
    assert sample["charge_uah"] is None
    assert sample["temperature_tenths_c"] is None
    assert sample["level"] is None
    assert sample["pss_kib"] == 456


def test_charge_drop_is_none_when_the_counter_is_unusable():
    base = snapshot(BATTERY, MEMORY)

    def sample(counter):
        return dict(base, charge_uah=counter)
    # missing, zero, or the 32-bit sentinel some phones report
    for bad in (None, 0, 2147483647):
        assert summarize([sample(5000), sample(bad)])["device_charge_drop_uah"] is None
        assert summarize([sample(bad), sample(4000)])["device_charge_drop_uah"] is None
    # a rising counter (phone was charged) is not reported as a negative drop
    assert summarize([sample(4000), sample(5000)])["device_charge_drop_uah"] is None


def test_summary_uses_first_and_last_samples_and_the_highest_pss():
    base = snapshot(BATTERY, MEMORY)
    rows = [dict(base, charge_uah=9000, pss_kib=100), dict(base, charge_uah=8800, pss_kib=900),
            dict(base, charge_uah=8500, pss_kib=300)]
    out = summarize(rows)
    assert out["device_charge_drop_uah"] == 500
    assert out["peak_sampled_pss_kib"] == 900
    assert out["samples"] == 3
    assert out["start"] is rows[0] and out["end"] is rows[-1]
