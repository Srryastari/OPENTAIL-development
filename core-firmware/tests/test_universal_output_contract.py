#!/usr/bin/env python3
"""Regression fence: vehicle/bench pixel counts never become firmware limits.

This is a source contract, not a substitute for ESP-IDF compilation, NVS
migration checks, measured FPS, output timing or physical hardware acceptance.
"""
from pathlib import Path

root = Path(__file__).resolve().parents[1] / "main"
output = (root / "output_manager.h").read_text(encoding="utf-8")
board = (root / "board_config.h").read_text(encoding="utf-8")
output_impl = (root / "output_manager.c").read_text(encoding="utf-8")
core = (root / "opentail_core.c").read_text(encoding="utf-8")
kconfig = (root / "Kconfig.projbuild").read_text(encoding="utf-8")
# One board-selected safe ceiling controls layout and final pixel output;
# do not fork another magic 32-channel ceiling.
assert '#include "board_config.h"' in output_impl
assert '.brightness_cap=OT_MAX_BRIGHTNESS' in output_impl
# Requests and trigger colors retain the full 8-bit range. The single
# reported software ceiling is applied once, ratio-preservingly, at the final
# CORE RGB boundary rather than silently pre-clamping individual color paths.
assert "static inline ot_rgb_t ot_om_limit_brightness" in output
assert "if(peak<=ceiling)return color;" in output
assert "color.r=(uint8_t)(((uint32_t)color.r*ceiling+(uint32_t)peak/2u)/peak);" in output
assert "ot_om_limit_brightness(c,(uint8_t)OT_MAX_BRIGHTNESS)" in core
assert "if(brightness>OT_MAX_BRIGHTNESS)" not in output_impl
assert "if(n>OT_MAX_BRIGHTNESS)" not in output_impl

# Hardware/build allocation limits are independent of vehicle examples.
assert "#define OT_OM_OUTPUTS OT_CHAIN_COUNT" in output
assert "#define OT_OM_MAX_PIXELS_PER_OUTPUT ((unsigned)CONFIG_OPENTAIL_BUFFER_PIXELS_PER_OUTPUT)" in output
assert "config OPENTAIL_BUFFER_PIXELS_PER_OUTPUT" in kconfig
assert "#define OT_CHAIN_PIXELS OT_OM_MAX_PIXELS_PER_OUTPUT" in board
assert "OT_SMALL_BENCH_LAYOUT" not in board
assert "OT_LAYOUT_SECTIONS {6,6,6,6,6" not in board

# Output Manager diagnostics must never acknowledge a partial mapping as a
# valid 200 response when cJSON allocation fails under memory pressure.
json_output=core.split("static cJSON *om_json_output(",1)[1].split(
    "static esp_err_t om_get(",1
)[0]
om_get=core.split("static esp_err_t om_get(",1)[1].split(
    "static esp_err_t om_post(",1
)[0]
assert "if(!cal)goto oom;" in json_output
assert "if(!rgb||!w)goto oom;" in json_output
assert "if(!r||!white){cJSON_Delete(r);cJSON_Delete(white);goto oom;}" in json_output
assert "if(!entry)goto oom;" in json_output
assert "cJSON_Delete(entry);goto oom;" in json_output
assert "cJSON_Delete(item);" in json_output.split("oom:",1)[1]
assert 'if(!outputs){cJSON_Delete(obj);return respond_err(r,500,"out of memory");}' in om_get
assert 'if(!entry){cJSON_Delete(obj);return respond_err(r,500,"out of memory");}' in om_get
assert 'for(int i=0;i<OT_OM_OUTPUTS;i++){' in om_get
assert om_get.index("if(!entry){cJSON_Delete(obj);") < om_get.index("cJSON_PrintUnformatted(obj)")
# Out-of-memory status must leave hardware-owned data and output config unchanged.
assert "memcpy(om_outputs" not in om_get and "ot_om_defaults" not in om_get

# Panel journal validation must not nest two full-controller stack copies
# inside ot_cfg_activate's small internal FreeRTOS task stack.
panel_source=(root / "panel_zone.c").read_text(encoding="utf-8")
assert "static bool pz_join_into(" in panel_source
lane_validator = panel_source.split("bool ot_pz_lane_config_set_valid(", 1)[1].split("bool ot_pz_map_valid(", 1)[0]
assert "ot_pz_map_t empty" not in lane_validator
assert "ot_pz_controller_t joined" not in lane_validator
assert "hardware->active_pixels>OT_PZ_MAX_PIXELS" in lane_validator
assert "return pz_join_into(&maximum,map,&joined);" in panel_source
assert "if(!pz_join_into(lanes,map,&next))return false;" in panel_source

# Runtime driver length must follow each saved output, not a global max.
assert ".max_leds=pixels" in core
# Runtime RMT lengths now come from the active Panel/Zone lane snapshot,
# not the legacy Output Manager compatibility projection.
assert "strip_configure_channel(ch,pixels)" in core
assert "frame_ready[ch]=strip_configure_channel(ch,render_pixels[ch]);" in core
# Resize must not delete a live RMT output when blackout fails.
resize = core.split("static bool strip_configure_channel(",1)[1].split("static bool strip_init(",1)[0]
assert "(void)led_strip_clear(strip[ch]);" not in resize
assert "esp_err_t e=led_strip_clear(strip[ch]);" in resize
assert 'ot_st_set_fault("external pixel RMT clear failed");return false;' in resize
assert resize.index('if(e!=ESP_OK){') < resize.index('e=led_strip_del(strip[ch]);')
assert resize.index('e=led_strip_del(strip[ch]);') < resize.index('strip[ch]=NULL;strip_capacity[ch]=0;')

# Hierarchical Panel/Zone rendering iterates the per-frame physical lane
# length derived from the active lane snapshot, not the legacy flat output.
assert "for(unsigned px=0;px<render_pixels[ch];++px)" in core
assert "if(!frame_submitted[ch])continue;" in core
status = core.split("static esp_err_t status_get(httpd_req_t *r) {",1)[1].split("static esp_err_t caps_get(",1)[0]
# A single RMT lane fault must not reboot the whole controller or be counted
# as a completed multi-lane frame. It must invalidate any pending snapshot.
render = core.split("static void led_task(void *p) {",1)[1].split("void app_main(void) {",1)[0]
assert "ESP_ERROR_CHECK(led_strip_set_pixel" not in render
assert "ESP_ERROR_CHECK(led_strip_refresh_async(" not in render
assert "ESP_ERROR_CHECK(led_strip_refresh_async_done(" not in render
assert "bool output_failed[OT_CHAIN_COUNT]={false};" in render
# RMT resizing is asynchronous to profile Save. A failed new driver must not
# claim the output bank is ready, while intact lanes continue rendering.
assert "const bool all_configured=ot_frame_all_submitted(frame_ready,OT_CHAIN_COUNT);" in render
assert "native_outputs_ready=all_configured && output_runtime_fault_mask==0u;" in render
assert render.index("frame_ready[ch]=strip_configure_channel") < render.index("const bool all_configured=")
# A failed post-save RMT resize must latch the lane as failed. Otherwise a
# damaged/low-memory channel repeatedly deletes/reallocates the driver on
# every frame, starving healthy lanes and repeatedly logging faults.
configure=render.split("/* Reconfigure only after the preceding frame's async RMT transfers",1)[1].split(
    "const bool all_configured=ot_frame_all_submitted(",1
)[0]
assert "if(!output_failed[ch]){" in configure
assert "if(!frame_ready[ch]){" in configure
assert 'output_runtime_fault(ch,"reconfigure",ESP_FAIL);' in configure
assert "output_failed[ch]=true;" in configure
assert configure.index("frame_ready[ch]=strip_configure_channel(") < configure.index(
    'output_runtime_fault(ch,"reconfigure",ESP_FAIL);') < configure.index(
    "output_failed[ch]=true;") < configure.index("ot_frame_snapshot_unavailable((uint8_t)ch);")
assert "if(!frame_ready[ch])continue;" in render
assert "output_runtime_fault_mask|=(1u<<ch);" in core

assert render.index("native_outputs_ready=all_configured") < render.index("const uint32_t frame_ms=")
assert "if(!output_failed[ch])" in render
assert 'output_runtime_fault((unsigned)ch,"pixel write",e)' in render
assert 'output_runtime_fault((unsigned)ch,"transfer submit",e)' in render
assert 'output_runtime_fault((unsigned)ch,"transfer completion",e)' in render
assert "if(pixel_write_failed)continue;" in render
assert "if(frame_captured[ch])ot_frame_snapshot_complete(false);" in render
assert "frame_submitted[ch]=false;" in render
assert render.index("frame_submitted[ch]=false;") < render.index("const bool full_frame=")
assert "native_outputs_ready=false;" in core.split("static void output_runtime_fault(",1)[1].split("static void led_task",1)[0]
assert "output_runtime_fault_mask|=(1u<<ch);" in core
assert "faulted_outputs=output_runtime_fault_mask;" in status
assert r'\"failed_output_mask\":%lu' in status
# Completion telemetry is incremented only after the driver confirms success.
done_idx = render.index("esp_err_t e=led_strip_refresh_async_done(strip[ch]);")
refresh_idx = render.index("output_refreshes[ch]++;")
assert done_idx < refresh_idx
assert "if(e!=ESP_OK){" in render[done_idx:refresh_idx]
assert "continue;" in render[done_idx:refresh_idx]
assert "output_refreshes[ch]++" not in render.split("esp_err_t e=led_strip_refresh_async(strip[ch]);",1)[1].split("esp_err_t e=led_strip_refresh_async_done(strip[ch]);",1)[0]
# Pacing must account for only actually completed physical RMT lanes.
# A failed large output must never throttle good small lanes or their trigger updates.
assert "uint16_t longest_pixels=0; /* Only successfully refreshed RMT lanes. */" in render
success=render.split("esp_err_t e=led_strip_refresh_async_done(strip[ch]);",1)[1].split(
    "const bool all_settled=ot_frame_all_settled(",1
)[0]
assert success.index("if(e!=ESP_OK){") < success.index("continue;") < success.index(
    "if(render_pixels[ch]>longest_pixels)"
)
assert "longest_pixels=(uint16_t)render_pixels[ch];" in success
assert "ot_fps_pacer_observe(&pacer,work_us,longest_pixels)" in render
after_work=render.split("int64_t work_elapsed=esp_timer_get_time()-frame_started_us;",1)[1]
assert "if(local_outputs[ch].active_pixels>longest_pixels)" not in after_work
assert "ot_frame_all_settled(frame_ready,frame_submitted,render_pixels,OT_CHAIN_COUNT)" in core
assert "if(!native_rendering && all_settled)" in core
# Frame-completion accounting is a semantic guard, not a one-line formatting
# requirement. Full-frame completion must precede the only success counter,
# and the mutually exclusive failure branch must own the incomplete counter.
# The compiled test_ot_frame_contract.c independently tests the all-lanes gate.
completion_accounting = render.split("const bool full_frame=all_settled&&any_output_completed;",1)[1].split("if(frame_window_start_ms==0)",1)[0]
import re
assert re.search(r"\bif\s*\(\s*full_frame\s*\)\s*\{?\s*frame_window_frames\s*\+\+\s*;", completion_accounting)
assert len(re.findall(r"\bframe_window_frames\s*\+\+", render))==1
assert re.search(r"\bif\s*\(\s*!all_settled\s*\)\s*\{\s*portENTER_CRITICAL\(&state_lock\);\s*incomplete_frames\s*\+\+\s*;\s*portEXIT_CRITICAL\(&state_lock\);\s*\}", completion_accounting)
assert len(re.findall(r"\bincomplete_frames\s*\+\+", render))==1
# Timing samples and the measured FPS report cannot substitute for completed RMT.
assert completion_accounting.index("frame_window_frames++") < completion_accounting.index("completed_interval_count++") < completion_accounting.index("last_completed_us=completed_us;") < completion_accounting.index("incomplete_frames++")
assert "incomplete_frames" in core
assert "pixel_buffer_budget_per_output" in core
assert "max_configurable_pixels_per_output" in core
assert "configured_output_zones" in core
assert 'active_pixels_per_output' in core
# FPS diagnostics are written by render and read by the HTTP task.
# Reuse the existing critical section for the 32-bit telemetry snapshot.
assert "observed_fps=measured_fps;" in status.split("portEXIT_CRITICAL(&state_lock);",1)[0]
assert "(unsigned long)observed_fps" in status
assert "(unsigned long)measured_fps" not in status
# BLE startup and renderer readiness are independent; expose both for bench diagnosis.
assert "outputs_ready=native_outputs_ready;" in status
assert r'\"ble_ready\":%s' in status
assert r'\"outputs_ready\":%s' in status
# Build metadata precedes the random boot ID; keep the argument order
# synchronized with the JSON format and the compiled-image fingerprint.
assert 'OT_FW,elf_sha256,build_info->date,build_info->time,build_info->idf_ver,' in status
assert '(unsigned long)core_boot_id,elf_sha256,' in status
assert 'ble_startup_ready?"true":"false",ble_radio_ready?"true":"false"' in status
# A semantic version repeats across alpha commits; physical evidence needs
# the running ELF fingerprint to match the exact CI-generated firmware image.
assert '#include "esp_app_desc.h"' in core
assert 'char elf_sha256[65]={0};' in status
assert 'esp_app_get_elf_sha256(elf_sha256,sizeof(elf_sha256))' in status
assert r'\"elf_sha256\":\"%s\"' in status
assert 'outputs_ready?"true":"false","user-configured"' in status
assert r'\"ble_radio_ready\":%s' in status
assert "const bool ble_radio_ready=ot_ble_radio_ever_ready();" in status
assert "measured_fps=fps;" in core
assert "portENTER_CRITICAL(&state_lock);\n               measured_fps=fps;\n               portEXIT_CRITICAL(&state_lock);" in core
# A BLE client whose HMAC authorization was lost must not read a cached
# output configuration response, even on the same connected GATT session.
ble = (root / "ble_status.c").read_text(encoding="utf-8")
cfg_read = ble.split("static int cfg_read(",1)[1].split("static int cfg_write(",1)[0]
assert "if(conn!=active_conn || !authorized)return BLE_ATT_ERR_READ_NOT_PERMITTED;" in cfg_read
# A failed re-authentication on an already-authorized BLE connection is
# an explicit session revocation: end ONLY transient BLE-owned effects and
# invalidate cached responses, leaving standalone scenes and GPIO triggers.
cmd = ble.split("static int command_write(",1)[1].split(
    "/* BLE Output Config v1",1
)[0]
assert "const bool was_authorized=authorized;" in cmd
assert "authorized=owner_verify(buf+2);" in cmd
assert "last_result=ot_ble_parse(buf,n,token,&authorized,&show);" in cmd
assert "if(was_authorized && !authorized){" in cmd
revoked=cmd.split("if(was_authorized && !authorized){",1)[1].split(
    "if(last_result==OT_BLE_OK_SHOW",1
)[0]
for token in ("ot_ble_disconnect_show();", "cfg_reset();", "frame_reply_reset();"):
    assert token in revoked, token
assert revoked.index("ot_ble_disconnect_show();") < revoked.index("cfg_reset();") < revoked.index("frame_reply_reset();")
assert "static void cfg_reset(void);" in ble.split("static int command_write(",1)[0]
assert "static void frame_reply_reset(void);" in ble.split("static int command_write(",1)[0]

# All BLE and persisted effect boundaries use the same board contract.
# Keep the wire representation unchanged until physical output expansion is designed.
ble_show = (root / "ble_command.c").read_text(encoding="utf-8")
ble_fx = (root / "ble_fx_command.c").read_text(encoding="utf-8")
fx_presets = (root / "fx_preset_record.c").read_text(encoding="utf-8")
for adapter in (ble_show, ble_fx, fx_presets):
    assert "#include \"board_config.h\"" in adapter
    assert "(1u<<OT_OM_OUTPUTS)-1u" in adapter
# The legacy Show adapter retains its explicit configured cap. FX requests
# and saved scenes preserve the full 8-bit request; CORE applies the ceiling
# once at the final RGB boundary instead of rejecting a preset on save.
assert "OT_MAX_BRIGHTNESS" in ble_show
assert "OT_MAX_BRIGHTNESS" not in ble_fx
assert "OT_MAX_BRIGHTNESS" not in fx_presets
assert "ot_om_limit_brightness" in core

# BLE FX validation must follow the physical output count, not a vehicle or
# two-lane mask literal. Actual 12-output hardware/protocol support is future work.
assert "(req->chain_mask&~((1u<<OT_OM_OUTPUTS)-1u))!=0" in core
assert "req->chain_mask>3" not in core
# All output revisions, including future board variants, start at v1.
assert "static uint16_t om_revision[OT_OM_OUTPUTS];" in core
assert "for(unsigned o=0;o<OT_OM_OUTPUTS;o++)om_revision[o]=om_active_revision[o]=1u;" in core
assert "memcpy(om_revision,r->candidate_revision,sizeof(om_revision));" in core
assert "memcpy(om_active_revision,r->previous_revision,sizeof(om_active_revision));" in core
assert "om_revision[OT_OM_OUTPUTS]={1,1}" not in core
assert "OT_TARGET_FPS" not in core, "Do not revive a bench-specific fixed target FPS"
assert 'fps_policy' in core and 'adaptive_load_53_to_120' in core
assert 'ot_fps_pacer_observe(&pacer,work_us,longest_pixels)' in core
assert 'ot_fps_pacer_wait_us(&pacer,work_us)' in core
# The render task may wake early for a real trigger, but must not cut a
# requested long-chain frame wait short at the former fixed 30ms timeout.
assert 'ot_fps_pacer_wait_ticks(' in core
assert 'ulTaskNotifyTake(pdTRUE,timeout)' in core
assert 'ulTaskNotifyTake(pdTRUE,pdMS_TO_TICKS(30u))' not in core
assert 'input_sampler_task' in core and 'vTaskDelayUntil(&last_wake,period)' in core
assert 'frame_time_ms=(uint16_t)frame_delta_ms' in core
assert 'output_mask' in core
# All firmware preview endpoints select generic physical outputs, not car sides.
assert "static bool preview_output_mask(" in core
assert core.count("preview_output_mask(obj,&chain_mask)") == 2
preview = core.split("static esp_err_t fx_preview_post(",1)[1].split("static esp_err_t auto_preview_post(",1)[0]
auto = core.split("static esp_err_t auto_preview_post(",1)[1].split("static esp_err_t ",1)[0]
assert "uint8_t chain_mask=3u;" not in preview
assert "uint8_t chain_mask=3u;" not in auto
assert 'selection->valueint>all' in core
assert 'selection&&legacy' in core  # ambiguous legacy/canonical selectors rejected
assert '.chain_mask=(uint8_t)((1u<<OT_CHAIN_COUNT)-1u)' in core
assert 'unknown legacy chain name' in core
assert "legacy_example_zone_local" not in core

# NVS load must recover the previously saved profile even when v2 exists
# but is invalid. Boot migration must not write over either record.
load = core.split("static void om_load(void){",1)[1].split("static esp_err_t om_journal_read(",1)[0]
assert 'const char *const keys[]={"profile_v2","profile"}' in load
assert 'attempt<sizeof(keys)/sizeof(keys[0])&&!om_persistent' in load
assert 'nvs_get_blob(h,key,NULL,&n)' in load
assert 'nvs_set_blob' not in load and 'nvs_erase' not in load
assert 'valid=ot_om_valid(&stored.outputs[i])' in load

# Historical physical examples remain only in explicit test fixtures.
for production in (output, board, core):
    for obsolete in ("universal-1246-bench", "30-pixel-bench",
                     "1..623 active pixels", "Driver reserves 623 pixels",
                     "#define OT_OM_MAX_PIXELS_PER_OUTPUT 623"):
        assert obsolete not in production, obsolete

print("PASS: universal user-configured pixel counts; board budget only; dynamic per-output RMT lengths")

# Empty REST writes must use the same validated zero/zero geometry as BLE.
assert 'om_number(obj,"pixels",&pixels,0,OT_CHAIN_PIXELS)' in core
assert "cJSON_GetArraySize(zones)>=1" not in core
assert "ot_om_valid(&next)" in core
