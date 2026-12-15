#!/usr/bin/env python3
"""Source-level regression guard for the CORE HTTP Stop and capability contract.

This does not exercise the ESP32 HTTP server or physical LEDs. Host C tests and
the candidate bench flash must validate runtime behavior separately.
"""
import ast
import json
import re
from pathlib import Path

core = Path("main/opentail_core.c").read_text()
outputs = Path("main/output_manager.c").read_text()

def section(start, end):
    assert start in core and end in core, f"Missing endpoint: {start}"
    return core.split(start, 1)[1].split(end, 1)[0]

stop_core = section("static void core_stop_all_sources(void){",
                    "void ot_ble_stop_show(void){")
for required in (
    "demo.mode=OT_DEMO_OFF",
    "sim_mask=0u",
    "ble_owns_show=false",
    "ble_fx_enabled=false",
    "ot_fx_bank_stop_all(&fx_bank)",
    "native_show.mode=OT_SHOW_OFF",
    "stop_request_generation++",
    "ot_st_show_active(false)",
    "request_render_refresh()",
):
    assert required in stop_core, f"Global STOP must cancel software effects: {required}"
assert stop_core.index("portENTER_CRITICAL(&state_lock)") < stop_core.index(
    "ot_fx_bank_stop_all(&fx_bank)") < stop_core.index("portEXIT_CRITICAL(&state_lock)")
assert "pz_preview_cancel_pending_locked();" in stop_core
assert "pz_preview_cancel_all_locked();" in stop_core
assert stop_core.index("ot_fx_bank_stop_all(&fx_bank)") < stop_core.index(
    "pz_preview_cancel_all_locked()")
cancel_helper=section("static void pz_preview_cancel_pending_locked(void){",
                      "void ot_ble_panel_preview_cancel_lane(")
assert "if(pz_preview_commit_requested||pz_preview_commit_worker_active)return;" in cancel_helper
assert "if(!pz_preview[i].committing)ot_pz_preview_cancel(&pz_preview[i]);" in core
assert "live_input_mask=" not in stop_core
assert "tm_gpio_input_mask" not in stop_core
assert "gpio_set_level" not in stop_core
http_stop = section("static esp_err_t stop_post(httpd_req_t *r) {",
                    "extern const uint8_t ot_dev_console_start[]")
assert "core_stop_all_sources();" in http_stop
assert "physical inputs still take precedence" in http_stop
ble_stop = section("void ot_ble_stop_show(void){", "static bool fx_slot_key(")
assert "core_stop_all_sources();" in ble_stop
# Diagnostic countdown is derived from each live CORE FX zone, not the
# last temporary show deadline. Live parameter edits renew TTL without
# resetting running animation phase. Standalone NVS scenes have no TTL.
show_get = section("static esp_err_t show_get(httpd_req_t *r){", "static esp_err_t show_start(")
assert 'ot_fx_slot_active(slot,ms)' in show_get
assert 'if(slot->standalone){persistent=true;continue;}' in show_get
assert 'const uint32_t elapsed=ms-slot->refreshed_ms;' in show_get
assert 'if(duration-elapsed>remaining)remaining=duration-elapsed;' in show_get
assert 'if(persistent)remaining=0;' in show_get
assert r'\"persistent\":%s' in show_get
assert 'remaining=active?' not in show_get

show_stop = section("static esp_err_t show_stop(httpd_req_t *r){", "/* Provision an ephemeral")
assert "ble_fx_enabled=false" in show_stop and "ot_fx_bank_stop_all(&fx_bank)" in show_stop

# A Stop ACK must schedule the next render immediately even when adaptive
# output FPS is very low. The renderer alone still writes physical LEDs;
# Stop completion telemetry still depends on successful RMT refresh.
wake = section("static void request_render_refresh(void){", "static uint8_t live_input_mask")
assert 'task=render_task_handle;' in wake
assert wake.index("portEXIT_CRITICAL(&state_lock);") < wake.index("xTaskNotifyGive(task);")
for body in (stop_core, show_stop):
    assert body.index("portEXIT_CRITICAL(&state_lock);") < body.index("request_render_refresh();")
assert "core_stop_all_sources();" in ble_stop
ble_disconnect = section("void ot_ble_disconnect_show(void){", "static esp_err_t status_get(")
assert "if(owned_before)request_render_refresh();" in ble_disconnect
assert ble_disconnect.index("portEXIT_CRITICAL(&state_lock);") < ble_disconnect.index("request_render_refresh();")
render = section("static void led_task(void *p) {", "void app_main(void) {")
assert "if(!native_rendering && all_settled)" in render
assert "stop_render_generation=local_stop_generation;" in render
assert "ulTaskNotifyTake(pdTRUE,timeout)" in render
assert "uint32_t zone_elapsed=frame_ms-slot->started_ms;" in render

# Display control changes should schedule an immediate render as Stop does.
# Do not wake for a rejected request or hold the state spinlock while doing it.
starts = (
    section("static esp_err_t show_start(httpd_req_t *r){", "static esp_err_t show_stop("),
    section("bool ot_ble_apply_show(const ot_ble_show_packet_t *request){",
            "/* Runtime control over BLE"),
    section("static bool ot_ble_apply_fx_internal(", "bool ot_ble_apply_fx("),
    section("bool ot_ble_play_fx_preset(uint8_t slot){",
            "bool ot_ble_delete_fx_preset("),
)
assert "if(!ready)return respond_err(r,409" in starts[0]
assert starts[0].index('if(!ready)return respond_err(r,409') < starts[0].index("request_render_refresh();")
for body in starts[1:]:
    assert "if(ready)request_render_refresh();" in body
    assert body.index("portEXIT_CRITICAL(&state_lock);") < body.index("if(ready)request_render_refresh();")
# One-shot legacy preset loads dispatch through the same FX function.
assert "ot_ble_apply_fx_internal(&legacy.fx,true,NULL,NULL,false,NULL)" in starts[3], (
    "Legacy persisted FX must use the unchanged 2-color NVS record and pass "
    "an explicit absent tertiary pointer")

capabilities = section("static esp_err_t caps_get(httpd_req_t *r) {", "static esp_err_t status_led_get")
assert "snprintf(buf,sizeof(buf)" in capabilities
assert "OT_MAX_BRIGHTNESS_LIMIT" in capabilities
assert 'return send_json(r,buf);' in capabilities
literal = re.search(
    r'snprintf\(buf,sizeof\(buf\),\s*("(?:\\.|[^"\\])*")\s*,\s*\(unsigned\)OT_MAX_BRIGHTNESS_LIMIT\)',
    capabilities,
    re.S,
)
assert literal, "Capabilities must format valid JSON with the active configurable ceiling"
caps = json.loads(ast.literal_eval(literal.group(1)).replace("%u", "32"))
assert caps["brightness_cap"] == 32
assert caps["brightness_cap_is_measured_current_limit"] is False
assert caps["brightness_ceiling_configurable"] is True
assert "c->color_order=OT_OM_GRB;" in outputs
assert caps["color_order"] == "GRB", "First-boot color-order claim must match Output Manager"
assert caps["color_order_configurable"] is True
assert caps["wled_renderer"] == "compatibility"
assert caps["wled_pixel_parity_verified"] is False
assert caps["native_wled_firmware_unified"] is False
assert caps["hardware_failover"] is False and caps["bench_only"] is True
assert 'studio_gz_start' not in core, "CORE must not embed independent Studio"
assert '"/dev"' in core and 'dev_get' in core
assert 'fx_catalog_get' in core and 'fx_preview_post' in core
assert caps["ble_effect_id_count"] == 140, "CORE catalog must report native Startup/Shutdown effects"
assert caps["studio_embedded"] is False and caps["developer_console"] is True
print("CORE Stop, bench console routing, capabilities and independent Studio contract passed")
