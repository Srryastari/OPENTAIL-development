#!/usr/bin/env node
'use strict';
/* Guard the locked universal live-edit contract on every Android change.
 * Static checks do not claim phone/BLE/pixel hardware acceptance. */
const fs=require('fs'), assert=require('assert/strict');
const compose=fs.readFileSync('android/app/src/main/java/com/opentail/android/ComposeMainActivity.kt','utf8');
const project=fs.readFileSync('android/app/src/main/java/com/opentail/android/NativeProject.java','utf8');
const preview=fs.readFileSync('android/app/src/main/java/com/opentail/android/LiveBlePreview.kt','utf8');
const ble=fs.readFileSync('android/app/src/main/java/com/opentail/android/BleDiscovery.java','utf8');
const qa=fs.readFileSync('android/qa/check_release.py','utf8');

const zoneBlock=compose.split('private fun LayoutPage(t: Tone) {')[1].split('private fun addZoneAfter(')[0];
const triggerBlock=compose.split('private fun TriggersPage(t: Tone) {')[1].split('private fun AutoEventsPage(')[0];
const effectBlock=compose.split('private fun ShowModesPage(t: Tone) {')[1].split('private fun SequencePage(')[0];
const hardwareBlock=compose.split('private fun HardwareOutputEditor(t: Tone) {')[1];
assert(zoneBlock && triggerBlock && effectBlock && hardwareBlock);

for(const required of [
  'project.previewZoneOffsets(id, n)',
  'CapsuleSlider(n, 0, 10000, t,', 'finished={ applyLiveZone() }',
  'project.editZone(id,label,n,reverse)',
  'project.setPixelColor(id,activePixel,hex)',
  'project.clearPixelColor(id,activePixel)',
  'PaletteEditor("Pixel "+activePixel',
]) assert(zoneBlock.includes(required), 'Live layout regression: '+required);
const localSettings=compose.split('private fun SettingsPage(')[1].split('private fun SettingsDiagnostics(')[0];
assert(localSettings.includes('Title("Local project", t)') &&
       localSettings.includes('Field(name,"Project name",t)') &&
       localSettings.includes('name=it') && localSettings.includes('if (project.name(it)) refresh()') &&
       !zoneBlock.includes('Field(name,"Project name",t)'),
       'Renaming a phone project belongs in Local project settings.');
assert(compose.includes('autoEventPreviewEffect.intValue = effectId') &&
       compose.includes('EffectsPreview(t, eventPreviewId, animateOffline=true, settingsOverride=') &&
       !compose.includes('selectedEffect.intValue = effectId') &&
       compose.includes('enterOfflinePreview()'),
       'Auto Events preview stays local and never changes general Show Modes selection.');
assert(!zoneBlock.includes('ble.saveOutput(') && !zoneBlock.includes('ble.showFx('),
  'Authoring layout must never directly write a physical output mapping.');

for(const required of [
  'var selections by remember',
  'project.assignMany(selections,zoneId,!checked)',
  'confirmButton = { Pill("Done",t,true) { editing=false }',
  'Pill("Edit Selected", t, selections.isNotEmpty(), enabled=selections.isNotEmpty())'
]) assert(triggerBlock.includes(required), 'Live assignment-only trigger regression: '+required);
assert(triggerBlock.includes('project.editTriggerStyle(selections,null,hex)') &&
       !triggerBlock.includes('ble.showFx('),
       'Trigger edit must only assign zones, never effects or colors');
assert(!triggerBlock.includes('ble.saveOutput('),
 'Trigger authoring must never modify controller NVS.');

for(const required of [
  'EffectsPreview(', 'ApprovedWledEffectsEditor(',
  'onParam = { id,key,value ->',
  'onColor = { id,slot,rgb ->', 'onPalette = { id,selected ->',
  'previewCurrentEffect(id)',
  'livePreview.stop()'
]) assert(effectBlock.includes(required), 'Approved Live FX regression: '+required);
assert(!effectBlock.includes('onLiveToggle = {') &&
       !compose.includes('effects-live-toggle') &&
       compose.includes('stopControllerShow()') &&
       preview.includes('ble.stopShow()'),
       'Owner removed editor playback controls; authorized STOP contract must remain intact');

assert(triggerBlock.includes('project.assignMany(selections,zoneId,!checked)') &&
       !triggerBlock.includes('selections.forEach { project.assign('),
       'Multi-select assignments must commit once, not partially save per trigger');

for(const required of [
  'selectedPixels','pixelColor(String id,int pixel)',
  'setPixelColor(String id,int pixel,String hex)',
  'clearPixelColor(String id,int pixel)', 'synchronized boolean editZone',
  'painted.remove(key)','all.remove(id)',
]) assert(project.includes(required), 'v4 pixel-edit regression: '+required);

for(const required of [
  'class LiveBlePreview', 'private val intervalMs = 60L', 'handler.postDelayed(drain',
  'if (!armed) return', '!ble.canControl()', 'frame.effectId !in supportedIds()',
  'frame.brightness.coerceIn(0,255)', 'frame.paletteId', 'ble.showContinuousFx(', 'ble.showContinuousTertiaryFx(',
  'ble.canTertiaryFxFor(frame.effectId,frame.paletteId)', 'fun stop()',
  'handler.removeCallbacks(drain)', 'ble.stopShow()'
]) assert(preview.includes(required), 'Transient hardware preview regression: '+required);
assert(compose.includes('Text("Bluetooth · " + ble.connectionPhase()') &&
       compose.includes('Caption(bleMessage.value, t)'),
       'Connection status and transient diagnostics must remain separate');
const approvedPreview = compose.split('private fun EffectsPreview(t: Tone, effect: Int, animateOffline: Boolean = false, settingsOverride: IntArray? = null) {')[1]
  .split('private fun ShowModesPage(')[0];
assert(approvedPreview.includes('val columns = 30') &&
       approvedPreview.includes('val capsuleHeight = 24.dp.toPx()') &&
       approvedPreview.includes('val actualFrame = coreFrame.value') &&
       approvedPreview.includes('hasLiveColors -> actualFrame') &&
       approvedPreview.includes('Color(frame!!.colorAt(sample))') &&
       approvedPreview.includes('offlinePreview.value && hasProjectColors -> projectPaint') &&
       approvedPreview.includes('offlinePreview.value -> null') &&
       approvedPreview.includes('val readback = outputs[captureOutput.intValue]') &&
       approvedPreview.includes('Configured zone colors'),
   'Final preview must preserve 30 capsules and distinguish genuine CORE live frames from configured role colors.');
assert(compose.includes('if (offlinePreview.value) return') &&
       compose.includes('if(!foregroundActivity.value || offlinePreview.value || previewPaused.value || !ble.canCaptureFrame()) return') &&
       compose.includes('offlinePreview.value = true') &&
       compose.includes('livePreview.stop()'),
       'Preview Offline must not issue effect or frame capture commands');
// Only palette values actually implemented by current CORE may be sent.
// Selecting a local-only palette must stop any stale physical palette demo.
// Both continuous opcodes carry exactly the authorized 8-bit range.
const encoder=fs.readFileSync('android/app/src/main/java/com/opentail/android/ContinuousFxCommand.java','utf8');
const tertiaryEncoder=fs.readFileSync('android/app/src/main/java/com/opentail/android/TertiaryFxCommand.java','utf8');
assert((preview.match(/frame\.brightness\.coerceIn\(0,255\)/g)||[]).length===2 &&
       !preview.includes('frame.brightness.coerceIn(0,24)') &&
       encoder.includes('brightness<0||brightness>255') &&
       encoder.includes('(byte)brightness') &&
       tertiaryEncoder.includes('ContinuousFxCommand.encode('),
       'Full-range Show brightness must survive both wire paths; no legacy clamp');
const palette=fs.readFileSync('android/app/src/main/java/com/opentail/android/NativePaletteEngine.kt','utf8');
assert(palette.includes('fun coreSupports(effectId: Int, paletteId: Int): Boolean') &&
       palette.includes('BleFxPalettePolicy.isWireCandidate(effectId, paletteId)') &&
       palette.includes('fun corePreviewPalette(effectId: Int, selectedId: Int)'),
  'CORE palette support must remain a narrowly scoped protocol gate');
assert(preview.includes('val paletteId: Int,') &&
       preview.includes('NativePaletteEngine.coreSupports(frame.effectId, frame.paletteId)') &&
       preview.includes('frame.paletteId'),
  'Unsupported palette IDs must never enter a physical BLE FX packet');
const previewGate=compose.split('private fun previewCurrentEffect(effectOverride: Int? = null) {')[1]
  ?.split('private val importer =')[0];
assert(previewGate &&
       previewGate.includes('effectId !in supportedIds.value') &&
       previewGate.includes('!NativePaletteEngine.coreSupports(effectId, paletteId)') &&
       previewGate.indexOf('!NativePaletteEngine.coreSupports(effectId, paletteId)') <
         previewGate.indexOf('livePreview.arm()') &&
       previewGate.includes('livePreview.stop()') &&
       previewGate.includes('liveArmed.value = false') &&
       effectBlock.includes('previewCurrentEffect(id)') &&
       previewGate.includes('val paletteId = OfflinePreviewSettings.read(effectId)') &&
       previewGate.includes('paletteId = paletteId, // Exact validated selection'),
  'Owner-triggered Effects preview must reject unsupported palettes before arming BLE without silent fallback');
assert(compose.includes('supportedIds.value = emptySet() // never reuse another CORE\'s FX capability list'),
       'Disconnect must clear stale effect capability ownership');

assert(compose.includes('if (!livePreview.isArmed())') &&
       previewGate.includes('if (!ble.canControl()) return') &&
       previewGate.includes('if (supportedIds.value.isEmpty()) {') &&
       previewGate.includes('queuedShowPlayEffect=effectId') &&
       previewGate.includes('ble.readFxCapabilities()') &&
       previewGate.indexOf('if (!ble.canControl()) return') < previewGate.indexOf('livePreview.arm()'),
  'Owner-authorized live preview must retain secure gated arming; editor selection alone never starts live Show Mode.');
assert(!compose.includes('Preview live on CORE bench') &&
       compose.includes('Every editor is live.'),
  'No optional Live Edit Mode toggle permitted in Android.');
assert(!preview.includes('saveOutput(') && !preview.includes('fxPreset('),
  'Live FX preview cannot use NVS config or preset writes.');
assert(previewGate.includes('if (liveArmed.value)') && previewGate.includes('livePreview.stop()'),
 'Rejected current selection must stop obsolete physical playback; lifecycle detach remains separate.');
assert(hardwareBlock.includes('fun adjustZone(') &&
       hardwareBlock.includes('fun adjustOutput(') &&
       hardwareBlock.includes('ValueSlider("Start pixel · zero-based"') &&
       hardwareBlock.includes('next.put("pixels",total)') &&
       hardwareBlock.includes('it.put("pixels",remaining)') &&
       hardwareBlock.includes('if(!it.optBoolean("v4_advanced",false)||next.length()==0)') &&
       hardwareBlock.includes('structureVersion++') &&
       hardwareBlock.includes('PanelV4DraftCodec.MAX_LEDS') &&
       !hardwareBlock.includes('623') &&
       !hardwareBlock.includes('PixelStrip(t,') &&
       hardwareBlock.includes('layoutLiveEditPending.value=true') &&
       hardwareBlock.includes('fun applyPhysicalRanges(next: JSONObject): Boolean') &&
       hardwareBlock.includes('next.put("v4_advanced",true)') &&
       hardwareBlock.includes('item.put("start",nextStart)') &&
       hardwareBlock.includes('next.put("pixels",maxOf(next.optInt("pixels",0),end))') &&
       hardwareBlock.includes('outputDrafts[index] = draftText') &&
       compose.includes('queuePanelGeometryDraftUpdate()'),
       'Live hardware draft cursor/total and shared volatile preview must recompute with each slider gesture without duplicate UI.');
assert(hardwareBlock.includes('panelSaveQueuedLane=index') &&
       compose.includes('ble.savePanelV4(lane,requested,expected)') &&
       hardwareBlock.includes('PanelV4DraftCodec.encode(index,frozen,saved)') &&
       hardwareBlock.includes('val saved=editorLayout ?: return@Pill') &&
       hardwareBlock.includes('panelSaveDraftBase=saved') &&
       hardwareBlock.includes('outputCountText.toIntOrNull()!=frozen.getInt("pixels")') &&
       compose.includes('if(!snapshot.sameSavedLayout(expected))') &&
       ble.includes('!base.sameSavedLayout(expected)') &&
       !hardwareBlock.includes('throw IllegalStateException("Waiting for the controller layout")') &&
       hardwareBlock.includes('savingOutput.intValue=index') &&
       hardwareBlock.includes('if(savingOutput.intValue<0 && outputMessage.value.isNotBlank())') &&
       !hardwareBlock.includes('Caption("Saving…') &&
       hardwareBlock.includes('"Saving…" else "Save"') &&
       compose.includes('val completedSave = index == savingOutput.intValue') &&
       ble.includes('Arrays.equals(panelSaveWire,snapshot.wire)'),
  'Single Save must validate its draft, show Saving until CORE acknowledgement and require identical readback.');
assert(ble.includes('frameCapture.cancel();clearPreviewCommand();palette.reset(); // GATT close may never produce a disconnect callback') &&
       compose.includes('outputs.clear() // controller readback is no longer trusted; keep unsaved outputDrafts') &&
       compose.includes('outputDrafts[index] = confirmed.toString()') &&
       ble.includes('||fxCapsBusy||infoReadPending||triggerMapBusy||frameCapture.busy()||palette.busy()||nextPacket!=null||authPending||pairPending||challengePending'),
       'Disconnect and GATT operation sequencing regression');
assert(ble.includes('void showFx(') && ble.includes('void stopShow()'),
 'Preview must reuse authenticated CORE FX/STOP commands.');
// A STOP waiting for a BLE GATT transaction must never be overwritten by
// a later live-edit frame. Coalesced edits may follow, but not precede STOP.
const stopQueue = ble.split('private static boolean isStopPacket(byte[] data) {')[1]
  ?.split('@SuppressWarnings({"MissingPermission","deprecation"})')[0];
const queuePump = ble.split('private void pumpQueue(){')[1]?.split('private String preferredPending')[0];
assert(stopQueue && queuePump &&
  stopQueue.includes('nextPacket=Arrays.copyOf(data,data.length);') &&
  stopQueue.includes('afterStopPacket=null;') &&
  stopQueue.includes('frameCapture.busy() || palette.busy() || nextPacket!=null) {') &&
  stopQueue.includes('else if (isStopPacket(nextPacket))') &&
  stopQueue.includes('afterStopPacket=Arrays.copyOf(data,data.length);') &&
  stopQueue.includes('frameCapture.abortForStop();') &&
  queuePump.includes('pendingPacket=nextPacket;') &&
  queuePump.includes('nextPacket=isStopPacket(pendingPacket)?afterStopPacket:null;') &&
  queuePump.includes('afterStopPacket=null;'),
  'STOP priority and latest-following-FX ordering must survive GATT queue contention');
assert(ble.includes('pendingPacket = null; nextPacket = null; afterStopPacket = null;') &&
       (ble.match(/pendingPacket=null;nextPacket=null;afterStopPacket=null;/g)||[]).length >= 2 &&
       ble.includes('private void recoverStalledGatt(BluetoothGatt owner, String reason)'),
  'Post-STOP queue must reset on adapter off, reconnect and disconnect');
assert(qa.includes('test_native_source.cjs'), 'Release QA disconnected.');
// Owner P0: Show Modes must never silently discard the only Play gesture.
// The UI must expose a discoverable STOP and report the actual serialized
// FX reply, not infer light output from a GATT write or Pixel Probe.
const showModeScreen = compose.split('private fun ShowModesPage(t: Tone) {')[1]
  ?.split('private fun effectLabel(')[0];
assert(showModeScreen &&
  showModeScreen.includes('Pill("Play", t, enabled=chosen >= 0, strong=true) { playShowMode(chosen) }') &&
  showModeScreen.includes('Pill("Stop", t) { stopControllerShow() }') &&
  showModeScreen.includes('Caption(showModeNotice.value, t)') &&
  compose.includes('private fun playShowMode(effectId: Int)') &&
  compose.includes('queuedShowPlayEffect = null // STOP cancels a deferred Play/capabilities read.') &&
  compose.includes('showModeNotice.value = "Show not sent: CORE effect catalog is unavailable; tap Play to retry"') &&
  compose.includes('ble.setShowCommandListener { result ->') &&
  ble.includes('showCommandNotice(pendingPacket,response); // The actual serialized CORE reply.') &&
  ble.includes('showCommandNotice(pendingPacket,"ERR GATT WRITE");'),
  'Show Modes must expose Play + Stop, actionable preflight failures, and real CORE reply feedback.');

console.log('PASS: live authoring pixel/zone/trigger/effect contract; continuous authenticated CORE playback; no NVS writes on edit.');

 // PR90 bench regression: the existing physical controls and authenticated
 // editor gestures must actually reach CORE, including after Preview Offline.
 const controllerEditor = compose.split('private fun ShowModesPage(')[1].split('private fun effectLabel(')[0];
 assert(!controllerEditor.includes('if(liveArmed.value) previewCurrentEffect(id)') &&
        !controllerEditor.includes('if(liveArmed.value && key in') &&
        !controllerEditor.includes('if(liveArmed.value && slot < 2)') &&
        controllerEditor.includes('if(key in setOf("speed","intensity","brightness"))') &&
        controllerEditor.includes('previewCurrentEffect(id)') &&
        compose.includes('tertiary = if (ShowSelectionGate.thirdApplies(effectId,paletteId)') &&
        preview.includes('ble.showContinuousTertiaryFx(') &&
        preview.includes('ble.canTertiaryFxFor(frame.effectId,frame.paletteId)'),
        'Authenticated effect edits must not require an already-armed preview');
 assert(compose.includes('liveChainMask.intValue = mask\n                                offlinePreview.value = false') &&
        compose.includes('liveZoneMask.intValue = mask\n                            offlinePreview.value = false') &&
        compose.includes('previewCurrentEffect()'),
        'Explicit existing physical bench controls must leave Preview Offline');

 // Owner continuous-playback and release-control contract.
 assert(preview.includes('ble.showContinuousFx(') &&
        preview.includes('fun detach()') && !preview.includes('frame.paletteId, 5'),
        'Show Mode must not use TTL or a keepalive loop');
 assert(compose.includes('if(text=="Home") IconAction("Stop CORE show","stop",t)'), 'STOP must be available on Home');
 const lifecycle=compose.split('override fun onStop() {')[1].split('super.onDestroy()')[0];
 assert(!lifecycle.includes('livePreview.stop()') && lifecycle.includes('livePreview.detach()'),
        'Backgrounding must not stop CORE playback');
 assert(compose.includes('val localSketch = animateOffline && renderer.available()') &&
        !compose.includes('while(foregroundActivity.value && !offlinePreview.value && !previewPaused.value)'),
        'Connected preview must render locally without automatic snapshots');
 const releaseSettings=compose.split('private fun SettingsPage(')[1].split('private fun HardwareOutputEditor(')[0];
 assert(!releaseSettings.includes('ble.authorizeOrPair()') &&
        compose.includes('.then(if(label=="Firmware") Modifier.clickable(onClick=action) else Modifier)'),
        'Authorization belongs on Home; Firmware row is tappable');
 assert(!compose.includes('Title("CORE Output Manager"') &&
        compose.includes('Text("Output",color=t.fg') &&
        releaseSettings.includes('if(mappingExpanded) CoreTriggerMappingPage(t)'),
        'Output editing inline; developer input map only in Firmware');

assert(hardwareBlock.includes('ble.readPanelLaneSnapshot(index)') &&
       hardwareBlock.includes('Pill(if (savingOutput.intValue == index) "Saving…" else "Save"') &&
       hardwareBlock.includes('if(outputToolsOpen)') &&
       compose.includes('if(advancedOpen) {') &&
       compose.includes('layoutLiveEditPending.value=true') &&
       project.includes('updateZoneOrganization(String id, String field, String text)'),
       hardwareBlock.includes('Pill("Remove zone",t)') &&
       hardwareBlock.includes('if(outputToolsOpen) Pill("Test Solid Red') &&
       hardwareBlock.includes('if(outputToolsOpen) Pill("Check first LED') &&
       compose.includes('lastAutoGeometryRefresh.intValue!=modelRevision'),
       'Owner minimal Layout: single output chooser, visible removal, diagnostics under More, bounded auto-reload');
