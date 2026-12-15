package com.opentail.android

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import kotlin.math.cos
import kotlin.math.sin

/**
 * Kotlin + Jetpack Compose migration candidate. The Java v4 document model,
 * BLE GATT transport and codec stay available without conversion or WebView.
 * Strictly local authoring; only explicit, confirmed Settings controls send BLE.
 *
 * Sole Android launcher. On-phone visual and BLE acceptance are release gates,
 * not reasons to ship a second, divergent UI implementation.
 */
class ComposeMainActivity : ComponentActivity() {
    private val pages = listOf("Home", "Show Modes", "Layout", "Triggers", "Auto Events", "Settings")
    private lateinit var project: NativeProject
    private lateinit var ble: BleDiscovery
    private val revision = mutableIntStateOf(0)
    // Import/preset restoration replaces the local document; ordinary saves
    // must not reset in-progress TextField values (including typed spaces).
    private val projectLoadRevision = mutableIntStateOf(0)
    private val bleMessage = mutableStateOf("Disconnected")
    private val firmwareVersion = mutableStateOf<String?>(null)
    private val supportedIds = mutableStateOf(setOf<Int>())
    private val coreTriggerMapping = mutableStateOf<NativeTriggerMappingCodec.Snapshot?>(null)
    private val foundDevices = mutableStateMapOf<String, String>()
    private val outputs = mutableStateMapOf<Int, JSONObject>()
    // Snapshot behind the visible editor. BLE separately tracks whether a fresh
    // read is required before the controller can accept a write.
    private val outputLayouts = mutableStateMapOf<Int, PanelPreviewProtocol.LaneSnapshot>()
    // Editing drafts are retained across GATT disconnects and navigation;
    // only verified controller readback is allowed to replace them.
    private val outputDrafts = mutableStateMapOf<Int, String>()
    private val outputDirty = mutableStateMapOf<Int, Boolean>()
    private val outputLoadStatus = mutableStateMapOf<Int, String>()
    private val layoutAdvancedOpen = mutableStateOf(false)
    private val lastAutoGeometryRefresh = mutableIntStateOf(-1)
    private val layoutLiveEditPending = mutableStateOf(false)
    private val outputReadbackEpoch = mutableStateMapOf<Int, Int>()
    private val layoutDraftZoneCounts = mutableStateMapOf<Int, Int>()
    private val outputMessage = mutableStateOf("No device output read yet")
    private val savingOutput = mutableIntStateOf(-1)
    // Conditional diagnostic only; the approved Settings UI is unchanged when healthy.
    private val panelSyncWarning = mutableStateOf<String?>(null)
    private val panelStatusSummary = mutableStateOf("Panel telemetry unavailable")
    private val panelGeometryMessage = mutableStateOf("Connect and authorize to read CORE geometry")
    private val panelGeometryRevision = mutableIntStateOf(0)
    private val panelGeometryEpoch = mutableIntStateOf(0)
    private var panelGeometryLoadInProgress = false
    private var panelGeometryLoadLane = -1
    private var panelGeometryMapping: GeometryTransactionManager.LayoutMapping? = null
    private var panelGeometryActiveLane = -1
    private var panelGeometryAppliedMapping: GeometryTransactionManager.LayoutMapping? = null
    private var panelGeometryPlanTarget: GeometryTransactionManager.LayoutMapping? = null
    private var panelGeometryQueuedTarget: GeometryTransactionManager.LayoutMapping? = null
    private var panelGeometryBatches: Array<List<Array<PanelPreviewProtocol.UpdateDescriptor>>> =
        arrayOf(emptyList<Array<PanelPreviewProtocol.UpdateDescriptor>>(),emptyList<Array<PanelPreviewProtocol.UpdateDescriptor>>())
    private var panelGeometryNextBatch = intArrayOf(0,0)
    private var panelGeometryBeginRequested = booleanArrayOf(false,false)
    private var panelGeometryChanged = booleanArrayOf(false,false)
    private var panelGeometryActionStarted = booleanArrayOf(false,false)
    private var panelGeometryActionCommit = booleanArrayOf(false,false)
    private var panelGeometryActionDone = booleanArrayOf(false,false)
    private var panelGeometryBaseRevisions = intArrayOf(-1,-1)
    private var panelGeometryCommitRequested = false
    private var panelGeometryCancelRequested = false
    // A Save captures one owner-selected v4 draft and submits exactly one
    // durable upload after all volatile UPDATEs have been acknowledged.
    // No intermediate persistent preview COMMIT or manual Reload.
    private var panelSaveQueuedLane = -1
    private var panelSaveQueuedDraft: String? = null
    private var panelSaveDraftBase: PanelPreviewProtocol.LaneSnapshot? = null
    private var panelSaveTapMs = 0L
    private var panelSaveQueuedStartedMs = 0L
    private var panelSaveLastStep = ""
    private var panelIdleSaveRecovery: GeometryTransactionManager.IdleSaveRecovery? = null
    private var panelBeginRereadLane = -1
    // This is an elapsed-time limit, not 100 Compose polls; verified
    // UPDATE status may legitimately require multiple asynchronous reads.
    private val panelSaveAckTimeoutMs = 45_000L
    private val panelSaveSubmittedDrafts = mutableMapOf<Int,String>()
    // In-memory evidence only. Never restore a controller layout from a local
    // project, preferences, or an unconfirmed Save receipt.
    private data class PendingSaveReceipt(val proof:PanelV4DraftCodec.SaveReceipt,val draft:String)
    private val pendingSaveReceipts=mutableMapOf<Pair<String,Int>,PendingSaveReceipt>()
    private var panelGeometryDraftValid = true
    /** Lane-specific volatile previews. BLE owns the authoritative
     * transaction manager; the editor owns only unsaved UI batching.
     * Switching O1/O2 must never send CANCEL or alter the other lane's state. */
    private class LanePreviewState {
        var mapping: GeometryTransactionManager.LayoutMapping? = null
        var applied: GeometryTransactionManager.LayoutMapping? = null
        var plan: GeometryTransactionManager.LayoutMapping? = null
        var queued: GeometryTransactionManager.LayoutMapping? = null
        var batches: Array<List<Array<PanelPreviewProtocol.UpdateDescriptor>>> =
            arrayOf(emptyList(),emptyList())
        var nextBatch = intArrayOf(0,0)
        var begun = booleanArrayOf(false,false)
        var changed = booleanArrayOf(false,false)
        var actionStarted = booleanArrayOf(false,false)
        var actionCommit = booleanArrayOf(false,false)
        var actionDone = booleanArrayOf(false,false)
        var baseRevisions = intArrayOf(-1,-1)
        var commitRequested = false
        var cancelRequested = false
        var draftValid = true
    }
    private val lanePreviewStates = arrayOf(LanePreviewState(),LanePreviewState())

    private fun storeActiveLaneState() {
        val lane=panelGeometryActiveLane
        if(lane !in 0..1)return
        lanePreviewStates[lane].apply {
            mapping=panelGeometryMapping;applied=panelGeometryAppliedMapping
            plan=panelGeometryPlanTarget;queued=panelGeometryQueuedTarget
            batches=panelGeometryBatches;nextBatch=panelGeometryNextBatch
            begun=panelGeometryBeginRequested;changed=panelGeometryChanged
            actionStarted=panelGeometryActionStarted;actionCommit=panelGeometryActionCommit
            actionDone=panelGeometryActionDone;baseRevisions=panelGeometryBaseRevisions
            commitRequested=panelGeometryCommitRequested
            cancelRequested=panelGeometryCancelRequested;draftValid=panelGeometryDraftValid
        }
    }

    private fun activateLaneState(lane:Int) {
        if(lane !in 0..1)return
        if(panelGeometryActiveLane==lane)return
        storeActiveLaneState()
        lanePreviewStates[lane].apply {
            panelGeometryMapping=mapping;panelGeometryAppliedMapping=applied
            panelGeometryPlanTarget=plan;panelGeometryQueuedTarget=queued
            panelGeometryBatches=batches;panelGeometryNextBatch=nextBatch
            panelGeometryBeginRequested=begun;panelGeometryChanged=changed
            panelGeometryActionStarted=actionStarted;panelGeometryActionCommit=actionCommit
            panelGeometryActionDone=actionDone;panelGeometryBaseRevisions=baseRevisions
            panelGeometryCommitRequested=commitRequested
            panelGeometryCancelRequested=cancelRequested;panelGeometryDraftValid=draftValid
        }
        panelGeometryActiveLane=lane
    }

    private fun anyLanePreviewActive():Boolean =
        panelGeometryMapping!=null ||
        lanePreviewStates.any { it.mapping!=null }

    private fun pumpEveryLaneGeometry() {
        val selected=captureOutput.intValue.coerceIn(0,1)
        storeActiveLaneState()
        for(lane in 0..1) {
            activateLaneState(lane)
            // Save owns admission for its selected lane until it chooses
            // verified idle geometry or a real preview BEGIN.
            if(panelGeometryMapping!=null &&
                !panelSaveSubmittedDrafts.containsKey(lane) &&
                !(panelSaveQueuedLane==lane&&!panelGeometryBeginRequested[lane]))
                pumpPanelGeometry()
        }
        activateLaneState(selected)
    }

    private val paletteTransferMessage = mutableStateOf("CORE palette v3 not negotiated")
    private val paletteV3Supported = mutableStateOf(false)
    private val paletteLoadedSlot = mutableIntStateOf(-1)
    private val paletteLoadedRevision = mutableLongStateOf(-1L)
    private val paletteLoadedStops = mutableStateOf("")
    private val paletteLoadedPresent = mutableStateOf(false)
    private val prefs by lazy { getSharedPreferences("opentail_native_ui_v1", Context.MODE_PRIVATE) }
    private val localMicrophone = MicAudioPeak()
    private var microphonePermissionRevision by mutableIntStateOf(0)
    private var microphonePermissionRequested = false
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        microphonePermissionRevision++
    }
    private lateinit var livePreview: LiveBlePreview
    private val liveArmed = mutableStateOf(false)
    private val stopNotice = mutableStateOf<String?>(null)
    // Show Modes reports real controller responses, not an inferred playback state.
    private val showModeNotice = mutableStateOf("Select an effect, then Play to send it to CORE.")
    private var queuedShowPlayEffect: Int? = null
    private val offlinePreview = mutableStateOf(false)
    private val offlineReplay = mutableIntStateOf(0)
    private val selectedEffect = mutableIntStateOf(0)
    // Auto Events visual inspection must never change Show Modes' selected
    // effect or navigate away to a general Effects page (owner Test 86).
    private val autoEventPreviewEffect = mutableIntStateOf(-1)
    private val liveChainMask = mutableIntStateOf(3)
    private val liveZoneMask = mutableIntStateOf(255)
    private val coreFrame = mutableStateOf<ExactLedFrame?>(null)
    private val captureMessage = mutableStateOf("CORE render snapshot not captured")
    private val captureError = mutableStateOf<String?>(null)
    private val sequenceMessage = mutableStateOf("")
    private val captureOutput = mutableIntStateOf(0)
    private val previewPaused = mutableStateOf(false)
    private val foregroundActivity = mutableStateOf(false)
    private val foregroundEpoch = mutableIntStateOf(0)
    // A verified snapshot is valid only for the UI state and output at the
    // time its capture began. Old asynchronous GATT replies cannot resurrect
    // pixels after an edit, disconnect, or switch into offline preview.
    private var frameRevision by mutableLongStateOf(0L)
    private var pendingFrameRevision = -1L
    private var pendingFrameOutput = -1

    private fun invalidateCoreFrame() {
        frameRevision++
        pendingFrameRevision = -1L
        pendingFrameOutput = -1
        coreFrame.value = null
        captureMessage.value = "CORE frame not captured"
        captureError.value = null
    }

    private fun stopControllerShow() {
        queuedShowPlayEffect = null // STOP cancels a deferred Play/capabilities read.
        showModeNotice.value = if(ble.canControl())
            "STOP requested; awaiting CORE acknowledgement"
        else "STOP not sent: reconnect and authorize CORE"
        stopNotice.value = if(ble.canControl()) null else "STOP not sent: reconnect and authorize CORE"
        livePreview.stop()
        liveArmed.value = false
        invalidateCoreFrame()
    }

    private fun enterOfflinePreview() {
        if (liveArmed.value) {
            livePreview.detach()
            liveArmed.value = false
        }
        offlinePreview.value = true
        invalidateCoreFrame()
    }

    // Explicit Play is independent of changing the editor's selected effect.
    // On an authorized link, read capabilities once if their initial BLE read
    // did not complete. A deferred request cannot survive STOP or disconnect.
    private fun playShowMode(effectId: Int) {
        queuedShowPlayEffect = null
        if (!ShowSelectionGate.isCurrent(effectId,selectedEffect.intValue)) return
        if (effectId < 0 || NativeEffectCatalog.autoEventOnly(effectId)) {
            showModeNotice.value = "Select a Show Modes effect before playing"
            return
        }
        if (!ble.canControl()) {
            showModeNotice.value = "Show not sent: connect and authorize the CORE owner"
            return
        }
        offlinePreview.value = false // Explicit Play exits local-only design mode.
        if (supportedIds.value.isEmpty()) {
            queuedShowPlayEffect = effectId
            showModeNotice.value = "Reading CORE effect capabilities before Play"
            ble.readFxCapabilities()
            return
        }
        previewCurrentEffect(effectId)
    }

    // A single gesture updates the on-screen design immediately. When the
    // owner has explicitly armed a physical bench preview, the same gesture
    // also coalesces an ephemeral BLE FX update to the already-saved zones.
    private fun previewCurrentEffect(effectOverride: Int? = null) {
        invalidateCoreFrame() // any parameter change invalidates the frozen CORE frame
        if (offlinePreview.value)
            showModeNotice.value = "Offline design only; tap Play to send an effect to CORE"
        if (offlinePreview.value) return // Settings Preview Offline cannot send BLE edits
        // Live editing is the DEFAULT. Offline rendering always updates;
        // if owner-authorized BLE can preview this effect, stream the gesture
        // automatically without an extra "Live Edit Mode" switch.
        val effectId = effectOverride ?: selectedEffect.intValue
        // Stale gestures or delayed capability responses cannot revive the previous selection.
        if (!ShowSelectionGate.isCurrent(effectId,selectedEffect.intValue) ||
            prefs.getInt("effectId",-1)!=effectId) return
        if (!ble.canControl())
            showModeNotice.value = "Show not sent: connect and authorize the CORE owner"
        else if (supportedIds.value.isEmpty())
            showModeNotice.value = "Show not sent: CORE effect catalog is unavailable; tap Play to retry"
        if (!ble.canControl()) return
        if (supportedIds.value.isEmpty()) {
            queuedShowPlayEffect=effectId
            ble.readFxCapabilities()
            return
        }
        queuedShowPlayEffect=null
        // The selected effect owns its palette; delayed global/editor state
        // must not replace it. ID 0 is the renderer's effect-specific default.
        val paletteId = OfflinePreviewSettings.read(effectId) { key,fallback ->
            prefs.getInt(key,fallback)
        }[5]
        // Preflight BEFORE arming or coalescing a BLE packet. Otherwise
        // changing the effect, speed or color could silently replay palette
        // zero while the screen still shows an unsupported selected palette.
        if (effectId !in supportedIds.value ||
            !NativePaletteEngine.coreSupports(effectId, paletteId)) {
            // Rejected current selection must not leave the previously selected
            // effect running. Existing serialized STOP ordering is retained.
            if (liveArmed.value) {
                livePreview.stop()
                liveArmed.value = false
            }
            showModeNotice.value = if (effectId !in supportedIds.value)
                "Show not sent: selected effect is unsupported by this CORE"
            else "Show not sent: selected palette is unsupported by this CORE effect"
            bleMessage.value = showModeNotice.value
            return
        }
        if (!livePreview.isArmed()) {
            if (!livePreview.arm()) {
                showModeNotice.value = "Show not sent: CORE continuous FX capability unavailable or unauthorized"
                return
            }
            liveArmed.value = true
        }
        showModeNotice.value = "Show queued; awaiting controller command result"
        livePreview.update(LiveBlePreview.Frame(
            effectId = effectId,
            chainMask = liveChainMask.intValue,
            zoneMask = liveZoneMask.intValue,
            foreground = prefs.getInt("foreground", -1),
            background = prefs.getInt("background", 0xff000000.toInt()),
            brightness = prefs.getInt("brightness", 160),
            speed = prefs.getInt("speed", 128),
            intensity = prefs.getInt("intensity", 128),
            paletteId = paletteId, // Exact validated selection, never a substituted zero.
            tertiary = if (ShowSelectionGate.thirdApplies(effectId,paletteId) &&
                (prefs.contains("wled.${effectId}.color2") ||
                 prefs.contains("wled.${effectId}.accent")))
                prefs.getInt("wled.${effectId}.color2",
                    prefs.getInt("wled.${effectId}.accent",0xff000000.toInt()))
                else null
        ))
    }

    // Repeatable bench-only light test. Do not inherit Show Modes colors,
    // brightness, palette, effect selection or an unsaved Output draft.
    // This is a volatile command request, NOT proof of light output.
    private fun testSavedOutputSolidRed(index: Int) {
        val liveDraft = runCatching {
            JSONObject(outputDrafts[index] ?: outputs[index]?.toString() ?: "{}")
        }.getOrNull()
        val hasLiveZone = liveDraft?.optJSONArray("zones")?.let { sections ->
            (0 until sections.length()).any { z ->
                (sections.optJSONObject(z)?.optInt("pixels",0) ?: 0)>0
            }
        } ?: false
        val hasConfirmedZone = runCatching {
            ble.lastConfirmedPanelSnapshot(index)?.let { PanelPreviewProtocol.MapIdentity.parse(it) }
                ?.zones?.any { it.ranges.any { r -> r.count>0 } } ?: false
        }.getOrDefault(false)
        val liveGeometryActive = ble.panelGeometryManager(index)?.state() ==
            GeometryTransactionManager.State.ACTIVE &&
            panelGeometryActiveLane==index &&
            panelGeometryAppliedMapping?.lane(index)?.zones?.any { it.count>0 }==true &&
            panelGeometryPlanTarget==null && panelGeometryQueuedTarget==null &&
            panelGeometryDraftValid && !panelGeometryCommitRequested
        if(index !in 0..1 || !ble.canControl() ||
            !(hasConfirmedZone || (liveGeometryActive && hasLiveZone))) {
            outputMessage.value =
                "Solid Red needs a controller-accepted, nonempty live or saved zone. Trigger roles and Save are not required."
            return
        }
        if (0 !in supportedIds.value || !ble.canContinuousFx()) {
            outputMessage.value = "Red test unavailable: controller Solid/continuous capability not confirmed"
            return
        }
        invalidateCoreFrame()
        offlinePreview.value = false // explicit bench Test exits offline preview
        liveChainMask.intValue = 1 shl index
        liveZoneMask.intValue = 255
        if (!livePreview.isArmed() && !livePreview.arm()) {
            outputMessage.value = "Red test unavailable: controller playback could not be armed"
            return
        }
        liveArmed.value = true
        livePreview.update(LiveBlePreview.Frame(
            effectId = 0, chainMask = 1 shl index, zoneMask = 255,
            foreground = 0xffff0000.toInt(), background = 0xff000000.toInt(),
            brightness = 24, speed = 128, intensity = 128, paletteId = 0
        ))
        val panelKnown = ble.lastConfirmedPanelSnapshot(index) != null
        outputMessage.value = "Solid Red requested on O" + (index + 1) +
            " (24/255 bench cap). Check BLE FX reply; " +
            (if (panelKnown) "confirm active Panel/Zone routing."
             else "Panel v4 geometry not read back; Output v1 alone cannot prove playback.")
    }

    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val input = contentResolver.openInputStream(uri)
                    ?: throw java.io.IOException("Cannot open selected document")
                val data = input.bufferedReader().use { reader -> NativeProjectDocumentIo.readBounded(reader) }
                val imported = project.importJson(data)
                outputMessage.value = if (imported) "Local project imported" else "Invalid v4 project"
                if (imported) refreshLoadedProject()
            } catch (e: Exception) { outputMessage.value = "Import failed: " + (e.message ?: "invalid file") }
        }
    }
    private val exporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            try {
                val output = contentResolver.openOutputStream(uri)
                    ?: throw java.io.IOException("Cannot open output document")
                output.bufferedWriter().use { it.write(project.exportJson()) }
                outputMessage.value = "Local project exported"
            } catch (e: Exception) { outputMessage.value = "Export failed: " + (e.message ?: "storage error") }
        }
    }
    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF)
                ble.onAdapterDisabled()
            else if (state == BluetoothAdapter.STATE_ON) ble.onAdapterEnabled()
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        project = NativeProject(this)
        selectedEffect.intValue = prefs.getInt("effectId", 0)
        ble = BleDiscovery(this) { status -> runOnUiThread {
            bleMessage.value = status
            if (status.contains("OK AUTH") && ble.canControl())
                ble.readFxCapabilitiesAfterAuth()
            if (!ble.isConnected()) {
                firmwareVersion.value = null
                // A preview session cannot survive a lost GATT connection.
                // Keep local Layout edits, but discard all pending shadow-map
                // batches; only fresh CORE readback can start the next preview.
                val hadPreview = anyLanePreviewActive()
                val wasLoading = panelGeometryLoadInProgress
                panelGeometryLoadInProgress = false
                panelGeometryLoadLane = -1
                if(hadPreview) {
                    for(lane in 0..1) {
                        activateLaneState(lane)
                        clearPanelGeometryPreview("CORE disconnected; both unsaved drafts remain local. Reconnect for authoritative readback.")
                    }
                }
                else if (wasLoading) {
                    panelGeometryMessage.value = "CORE disconnected during readback; reconnect to refresh output status."
                    panelGeometryRevision.intValue++
                }
            }
            if (!ble.canControl()) {
                queuedShowPlayEffect = null
                showModeNotice.value = "Controller disconnected or not authorized; no Show command available"
                invalidateCoreFrame()
                supportedIds.value = emptySet() // never reuse another CORE's FX capability list
                coreTriggerMapping.value = null // never reuse another controller's physical input mapping
                outputs.clear() // controller readback is no longer trusted; keep unsaved outputDrafts
                outputLayouts.clear()
                panelSaveDraftBase=null
                panelSaveTapMs=0L
                if (savingOutput.intValue >= 0)
                    outputMessage.value = if(panelSaveSubmittedDrafts.containsKey(savingOutput.intValue))
                        "Connection lost. Reconnect to check whether your layout was saved."
                    else "Connection lost before saving. Your edits are still here."
                savingOutput.intValue = -1
                panelSaveQueuedLane = -1 // uncertain BLE state: no automatic Save replay
                panelSaveQueuedDraft = null
                panelSaveQueuedStartedMs = 0L
                panelSaveLastStep = ""
                panelIdleSaveRecovery=null
                panelSaveSubmittedDrafts.clear()
                paletteV3Supported.value = false
                paletteLoadedSlot.intValue = -1
                paletteLoadedRevision.longValue = -1L
                paletteLoadedStops.value = ""
                paletteLoadedPresent.value = false
            }
            if (!ble.canControl() && liveArmed.value) {
                livePreview.detach()
                liveArmed.value = false
            }
        } }
        ble.setInfoListener { version ->
            runOnUiThread { firmwareVersion.value = version }
        }
        ble.setPanelStatusListener({ status ->
            runOnUiThread {
                panelStatusSummary.value = if(status==null) "Panel telemetry disconnected" else
                    status.diagnosticSummary()
                panelGeometryRevision.intValue++
                pumpEveryLaneGeometry()
            }
        }, { decision ->
            runOnUiThread {
                panelSyncWarning.value = if(decision.warning) decision.message else null
                if(decision.warning) {
                    panelGeometryMessage.value="CORE geometry warning: "+decision.message
                    panelGeometryRevision.intValue++
                }
            }
        })
        ble.setPanelSnapshotListener { snapshot ->
            runOnUiThread {
                if(snapshot!=null) {
                    updateSavedLayout(snapshot)
                    onPanelGeometrySnapshot(snapshot)
                }
            }
        }
        livePreview = LiveBlePreview(ble, { supportedIds.value }) { message ->
            runOnUiThread { bleMessage.value = message }
        }
        ble.setShowCommandListener { result ->
            runOnUiThread { showModeNotice.value = result }
        }
        ble.setFrameListener { output, sequence, rgb, error ->
            runOnUiThread {
                if (pendingFrameRevision != frameRevision ||
                    pendingFrameOutput != output || offlinePreview.value ||
                    !ble.canCaptureFrame()) return@runOnUiThread
                pendingFrameRevision = -1L
                pendingFrameOutput = -1
                if (error != null || rgb == null) {
                    coreFrame.value = null
                    captureMessage.value = error ?: "No CORE frame returned"
                    captureError.value = captureMessage.value
                } else {
                    runCatching { ExactLedFrame.fromCoreRgb888(output, sequence, rgb) }
                        .onSuccess {
                            coreFrame.value = it
                            captureError.value = null
                            captureMessage.value = "Verified CORE RGB888 snapshot · output " +
                                (output + 1) + " · frame " + sequence + " · " + it.size() + " LEDs"
                        }
                        .onFailure {
                            coreFrame.value = null
                            captureMessage.value = "Invalid CORE RGB888 frame"
                            captureError.value = captureMessage.value
                        }
                }
            }
        }
        ble.setPreferredListener { address ->
            runOnUiThread { prefs.edit().putString("preferred_ble_address", address).apply() }
        }
        ble.setScanResultListener { address, label ->
            runOnUiThread { foundDevices[address] = label }
        }
        ble.setTriggerMapListener { mapping ->
            runOnUiThread { coreTriggerMapping.value = mapping }
        }
        ble.setFxCapabilitiesListener { data ->
            val available = runCatching {
                val list = JSONArray(data)
                (0 until list.length()).map { list.optInt(it) }.toSet()
            }.getOrDefault(emptySet())
            runOnUiThread {
                supportedIds.value = available
                queuedShowPlayEffect?.let { pending ->
                    queuedShowPlayEffect = null
                    if (!ShowSelectionGate.isCurrent(pending,selectedEffect.intValue) || offlinePreview.value)
                        Unit // Stale deferred Play must not overwrite a newer selection.
                    else if (!ble.canControl())
                        showModeNotice.value = "Show cancelled: controller owner authorization unavailable"
                    else if (pending !in available)
                        showModeNotice.value = "Show not sent: CORE did not report selected effect capability"
                    else playShowMode(pending) // Only the original explicit Play may resume.
                }
            }
        }
        ble.setPaletteListener { result ->
            runOnUiThread {
                paletteTransferMessage.value = result.message
                paletteV3Supported.value = result.capable && ble.canControl()
                if (!result.ok) {
                    paletteLoadedSlot.intValue = -1 // failed/ambiguous save requires new QUERY
                    paletteLoadedRevision.longValue = -1L
                } else if (result.index in 0..127) {
                    paletteLoadedSlot.intValue = result.index
                    paletteLoadedRevision.longValue = result.revision
                    paletteLoadedPresent.value = result.present
                    paletteLoadedStops.value = if (result.stops != null)
                        NativePaletteV3.formatStops(result.stops) else ""
                }
            }
        }
        ble.setPixelProbeListener { result ->
            runOnUiThread { outputMessage.value=result }
        }
        ble.setConfigListener { raw ->
            try {
                val response = JSONObject(raw)
                outputMessage.value = response.optString("message", "CORE output result")
                val index = response.optInt("index", -1)
                val panelResult=response.optBoolean("panelResult")
                val completedSave = index == savingOutput.intValue && panelResult
                val submittedDraft = panelSaveSubmittedDrafts[index]
                val ownerEditedAfterSave = submittedDraft!=null &&
                    outputDrafts[index]!=submittedDraft
                if(panelResult && index in 0..1)
                    outputLoadStatus[index] = if(response.optBoolean("ok")) "ready" else "error"
                if (completedSave) {
                    // Only byte-identical readback is durable confirmation.
                    if(submittedDraft!=null && panelSaveTapMs>0L) {
                        val elapsed=SystemClock.elapsedRealtime()-panelSaveTapMs
                        Log.i("OpenTailPanelSave","lane="+index+" confirmed="+response.optBoolean("ok")+" tap_to_result_ms="+elapsed)
                    }
                    panelSaveTapMs=0L
                    savingOutput.intValue = -1
                    panelSaveSubmittedDrafts.remove(index)
                }
                if (panelResult && response.optBoolean("ok") && index in 0..1)
                    response.optJSONObject("output")?.let {
                        pendingSaveReceipts.remove(ble.authenticatedControllerIdentity() to index)
                        val confirmed = JSONObject(it.toString())
                        outputs[index] = confirmed
                        // Initial/reconnect reads must not erase an edited draft.
                        if ((!ownerEditedAfterSave && completedSave) ||
                            outputDirty[index] != true) {
                            outputDrafts[index] = confirmed.toString()
                            outputDirty[index] = false
                            outputReadbackEpoch[index] = (outputReadbackEpoch[index] ?: 0) + 1
                        }
                        layoutDraftZoneCounts[index] = confirmed.optJSONArray("zones")?.length() ?: 0
                        // The firmware retired this lane's volatile lease
                        // atomically after durable readback. Retire only the
                        // Android session bookkeeping; do NOT send CANCEL,
                        // STOP or another COMMIT to the physical output.
                        if(completedSave)activateLaneState(index)
                        if(completedSave && panelGeometryMapping!=null &&
                            panelGeometryActiveLane==index) {
                            clearPanelGeometryPreview("Saved")
                            if(captureOutput.intValue!=index &&
                                outputDirty[captureOutput.intValue]==true)
                                layoutLiveEditPending.value=true
                        }
                        invalidateCoreFrame() // the saved/readback output may have changed
                    }
            } catch (_: Exception) { outputMessage.value = "Invalid output reply" }
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(adapterReceiver, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(adapterReceiver, filter)
        setContent { OpenTailShell() }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        ble.handlePermissions(requestCode, grantResults)
    }
    override fun onStart() {
        super.onStart()
        foregroundEpoch.intValue++
        foregroundActivity.value = true
        if (!ble.isConnected()) {
            prefs.getString("preferred_ble_address", null)?.let { ble.tryReconnect(it) }
        } else if (!ble.canControl()) {
            ble.authorizeOrPair()
        }
    }
    override fun onStop() {
        if(panelGeometryMapping!=null&&!panelGeometryCommitRequested)cancelPanelGeometryPreview()
        localMicrophone.stop()
        foregroundActivity.value = false
        ble.cancelPaletteTransfer() // no further NVS mutation after backgrounding
        ble.cancelFrameCapture()
        invalidateCoreFrame()
        if (liveArmed.value) {
            livePreview.detach()
            liveArmed.value = false
        }
        ble.stopScan()
        super.onStop()
    }
    override fun onDestroy() {
        unregisterReceiver(adapterReceiver)
        if (liveArmed.value) livePreview.detach()
        localMicrophone.stop()
        ble.shutdown()
        super.onDestroy()
    }
    private fun refresh() {
        invalidateCoreFrame() // local design changes invalidate an older CORE snapshot
        revision.intValue++
    }
    private fun refreshLoadedProject() {
        projectLoadRevision.intValue++
        refresh()
    }

    private data class Tone(val bg: Color, val surface: Color, val raised: Color,
                            val fg: Color, val muted: Color, val accent: Color, val red: Color)
    private fun tone(light: Boolean): Tone = if (light)
        Tone(Color.White, Color(0xFFF4F4F4), Color(0xFFE6E6E6),
             Color(0xFF181818), Color(0xFF606060), Color(0xFF242424), Color(0xFFBD3842))
    else Tone(Color.Black, Color(0xFF111111), Color(0xFF191919),
              Color(0xFFF5F5F5), Color(0xFFA7A7A7), Color.White, Color(0xFFED6472))

    @Composable
    private fun OpenTailShell() {
        val changed = revision.intValue // observe authoritative model revisions
        val geometryEpoch = panelGeometryEpoch.intValue
        LaunchedEffect(geometryEpoch) {
            if(geometryEpoch>0) {
                val heartbeats=GeometryTransactionManager.PanelHeartbeatSchedule()
                while(isActive) {
                    if(!anyLanePreviewActive()&&panelSaveQueuedLane<0)break
                    pumpEveryLaneGeometry()
                    if(panelSaveQueuedLane in 0..1) {
                        val editingLane=captureOutput.intValue.coerceIn(0,1)
                        activateLaneState(panelSaveQueuedLane)
                        pumpPanelQueuedSave()
                        activateLaneState(editingLane)
                    }
                    val now=SystemClock.elapsedRealtime()
                    heartbeats.pump(now) { lane ->
                        val manager=ble.panelGeometryManager(lane)
                        manager?.state()==GeometryTransactionManager.State.ACTIVE &&
                            ble.heartbeatPanelPreview(lane)
                    }
                    delay(100)
                }
            }
        }
        var page by rememberSaveable { mutableIntStateOf(0) }
        var backStack by remember { mutableStateOf(listOf<Int>()) }
        fun navigate(destination: Int) {
            if (destination !in pages.indices || destination == page) return
            backStack = backStack + page
            page = destination
        }
        // All six screens share one navigation stack. Native Compose
        // dialogs handle their own Back. When a field owns the IME, first
        // Back dismisses the keyboard rather than silently leaving the editor.
        val keyboardController = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        BackHandler(enabled = page != 0 || backStack.isNotEmpty()) {
            if (imeVisible) {
                keyboardController?.hide()
                focusManager.clearFocus()
            } else {
                page = backStack.lastOrNull() ?: 0
                backStack = backStack.dropLast(1)
            }
        }
        val pageScroll = remember(page) { ScrollState(0) } // new destination always starts at its header
        var light by remember { mutableStateOf(prefs.getBoolean("whiteMode", false)) }
        val t = remember(light) { tone(light) }
        val scheme = remember(light) {
            if (light) lightColorScheme(
                primary = t.accent, onPrimary = t.bg, background = t.bg,
                onBackground = t.fg, surface = t.surface, onSurface = t.fg,
                surfaceVariant = t.raised, onSurfaceVariant = t.fg, error = t.red
            ) else darkColorScheme(
                primary = t.accent, onPrimary = t.bg, background = t.bg,
                onBackground = t.fg, surface = t.surface, onSurface = t.fg,
                surfaceVariant = t.raised, onSurfaceVariant = t.fg, error = t.red
            )
        }
        MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalTextStyle provides TextStyle(
            fontFamily=FontFamily.SansSerif,fontSize=14.sp,letterSpacing=0.sp)) {
        Column(Modifier.fillMaxSize().background(t.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("OpenTail", color = t.fg, fontSize = 23.sp, fontWeight = FontWeight.Bold,
                     modifier = Modifier.weight(1f))
                UiIcon("bluetooth", t.muted)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=28.dp,vertical=12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pages.forEachIndexed { i, title ->
                    NavigationPill(i, title, t, page == i) {
                        // Avoid showing the previous event's preview when
                        // returning to Auto Events, which defaults to Startup.
                        if(page==4 && i!=4) autoEventPreviewEffect.intValue=-1
                        // Preview Offline remains active across tabs (Test 79).
                        navigate(i)
                    }
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(pageScroll)
                .padding(horizontal = 28.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (page) {
                    0 -> HomePage(t, { navigate(it) })
                    1 -> ShowModesPage(t)
                    2 -> LayoutPage(t)
                    3 -> TriggersPage(t)
                    4 -> AutoEventsPage(t) { effectId ->
                        autoEventPreviewEffect.intValue = effectId
                        offlineReplay.intValue++
                        enterOfflinePreview()
                    }
                    5 -> SettingsPage(t, { navigate(it) }, light) {
                        light = !light
                        prefs.edit().putBoolean("whiteMode", light).apply()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        }
        }
    }
    @Composable
    private fun Pill(label: String, t: Tone, selected: Boolean = false, enabled: Boolean = true, strong: Boolean = false, action: () -> Unit) {
        // Selected surfaces are neutral graphite, not colored brand accents.
        val fill = if(strong && t.bg==Color.Black) Color(0xFF444444) else if (selected) (if (t.bg == Color.Black) Color(0xFF303030)
            else Color(0xFFDEDEDE)) else if(t.bg==Color.Black) Color(0xFF2B2B2B) else t.raised
        Box(Modifier.height(28.dp).clip(RoundedCornerShape(99.dp))
                .background(fill)
                .semantics { if(!enabled) disabled() }
                .clickable(enabled=enabled,onClick = action).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                 color = if(enabled) t.fg else t.muted.copy(alpha=0.45f), maxLines = 1)
        }
    }
    // Native vector glyphs preserve the approved icon meanings without
    // emoji, downloaded fonts, WebView or an additional icon dependency.
    // Preserve the approved pill styling, but make the actual VISIBLE
    // +/- button 56x48dp. A large invisible wrapper around a tiny Pill
    // does not satisfy the physical phone accessibility requirement.
    @Composable
    private fun PixelStepPill(symbol: String, t: Tone, onClick: () -> Unit) {
        Box(Modifier.size(width=56.dp,height=48.dp)
            .clip(RoundedCornerShape(99.dp)).background(t.raised)
            .semantics { contentDescription=if(symbol=="+") "Add one pixel" else "Remove one pixel" }
            .clickable(onClick=onClick),contentAlignment=Alignment.Center) {
            Text(symbol,color=t.fg,fontSize=22.sp,fontWeight=FontWeight.Bold)
        }
    }
    @Composable
    private fun NavigationPill(index: Int, label: String, t: Tone,
                               selected: Boolean, action: () -> Unit) {
        val fill = if (selected) (if(t.bg == Color.Black) Color(0xFF303030) else Color(0xFFDEDEDE)) else t.raised
        Box(Modifier.height(36.dp).clip(RoundedCornerShape(99.dp))
            .background(fill).clickable(onClick = action)
            .padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) t.fg else t.muted, maxLines = 1)
        }
    }
    @Composable
    private fun NavigationGlyph(index: Int, color: Color) {
        Canvas(Modifier.size(17.dp)) {
            val u = size.minDimension / 24f
            when (index) {
                1 -> { // Show Modes: sparkle
                    val sparkle = Path().apply {
                        moveTo(12*u, 1*u); lineTo(15*u, 9*u)
                        lineTo(23*u, 12*u); lineTo(15*u, 15*u)
                        lineTo(12*u, 23*u); lineTo(9*u, 15*u)
                        lineTo(1*u, 12*u); lineTo(9*u, 9*u); close()
                    }
                    drawPath(sparkle, color)
                }
                2 -> { // Layout: four squares
                    for (row in 0..1) for (column in 0..1)
                        drawRect(color,
                            topLeft = Offset((2+column*11)*u, (2+row*11)*u),
                            size = androidx.compose.ui.geometry.Size(9*u, 9*u),
                            style = Stroke(2*u))
                }
                3 -> { // Triggers: lightning
                    val bolt = Path().apply {
                        moveTo(13*u, 1*u); lineTo(4*u, 13*u)
                        lineTo(11*u, 13*u); lineTo(9*u, 23*u)
                        lineTo(21*u, 9*u); lineTo(14*u, 9*u); close()
                    }
                    drawPath(bolt, color)
                }
                4 -> { // Auto Events: sun
                    drawCircle(color, 4.5f*u, Offset(12*u, 12*u),
                        style = Stroke(2*u))
                    for (ray in 0 until 8) {
                        val angle = ray * Math.PI / 4.0
                        val x = cos(angle).toFloat()
                        val y = sin(angle).toFloat()
                        drawLine(color, Offset((12+8*x)*u, (12+8*y)*u),
                            Offset((12+11*x)*u, (12+11*y)*u),
                            strokeWidth = 2*u)
                    }
                }
            }
        }
    }
    /** Preserve the single white Connect action from the approved UI. */
    @Composable
    private fun ConnectPill(onClick: () -> Unit) {
        Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(99.dp))
            .background(Color.White)
            .clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center) {
            Text("Connect", color = Color.Black, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
        }
    }
    @Composable
    private fun Panel(t: Tone, minHeight: Dp = 0.dp, fill: Color = t.surface, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().heightIn(min=minHeight).clip(RoundedCornerShape(20.dp))
            .background(fill)
            .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
    }
    @Composable
    private fun Caption(text: String, t: Tone) {
        Text(text, color = t.muted, fontSize = 12.sp, lineHeight = 17.sp)
    }
    @Composable
    private fun Title(text: String, t: Tone) {
        Row(Modifier.fillMaxWidth().padding(bottom=2.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color=t.fg, fontSize=23.sp, fontWeight=FontWeight.Bold)
            val index=pages.indexOf(text)
            if(index in 1..4) NavigationGlyph(index,t.muted)
            if(index==5) UiIcon("settings",t.muted)
            if(text=="Home") IconAction("Stop CORE show","stop",t) { stopControllerShow() }
        }
    }
    @Composable
    private fun Field(value: String, hint: String, t: Tone,
                      modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            cursorBrush = SolidColor(t.accent),
            textStyle = TextStyle(color = t.fg, fontSize = 14.sp),
            modifier = modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(99.dp))
                .background(t.surface).border(1.dp,t.muted.copy(alpha=0.45f),RoundedCornerShape(99.dp))
                .padding(horizontal = 18.dp, vertical = 11.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(hint, fontSize = 14.sp, color = t.muted)
                    inner()
                }
            }
        )
    }
    // Shared soft-capsule slider for all editors. Material3 retains keyboard,
    // accessibility and touch gestures; only the thumb/track are styled.
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun CapsuleSlider(value: Int, min: Int, max: Int, t: Tone,
                              change: (Int) -> Unit, finished: (() -> Unit)? = null) {
        val upper = max.coerceAtLeast(min + 1)
        val committed = value.coerceIn(min, upper).toFloat()
        // Keep the thumb responsive during every gesture, even while an
        // immediate SharedPreferences commit and JSON snapshot are in flight.
        var dragging by remember { mutableStateOf(false) }
        var dragValue by remember { mutableFloatStateOf(committed) }
        LaunchedEffect(committed, dragging) {
            if (!dragging) dragValue = committed
        }
        Slider(
            value = if (dragging) dragValue else committed,
            onValueChange = {
                dragging = true
                dragValue = it.coerceIn(min.toFloat(), upper.toFloat())
                change(dragValue.toInt().coerceIn(min, upper))
            },
            onValueChangeFinished = { dragging = false; finished?.invoke() },
            valueRange = min.toFloat()..upper.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = t.accent, activeTrackColor = t.accent,
                inactiveTrackColor = t.raised
            ),
            thumb = {
                Box(Modifier.size(20.dp)
                    .shadow(5.dp, RoundedCornerShape(99.dp),
                            ambientColor = t.accent.copy(alpha = 0.25f),
                            spotColor = t.accent.copy(alpha = 0.25f))
                    .clip(RoundedCornerShape(99.dp)).background(t.bg)
                    .border(1.dp,t.muted.copy(alpha=0.4f),RoundedCornerShape(99.dp)))
            },
            track = { state ->
                val progress = ((state.value - min) / (upper - min)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(99.dp)).background(t.raised)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress)
                        .clip(RoundedCornerShape(99.dp)).background(t.accent))
                }
            }
        )
    }
    @Composable
    private fun ValueSlider(title: String, value: Int, max: Int, t: Tone, change: (Int) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = t.fg, fontSize = 13.sp)
            Text(value.toString(), color = t.accent, fontSize = 13.sp)
        }
        CapsuleSlider(value, 0, max, t, change)
    }
    @Composable
    private fun PaletteEditor(label: String, color: Int, t: Tone, change: (Int) -> Unit) {
        var hex by remember(color) {
            mutableStateOf(String.format("#%06X", color and 0xffffff))
        }
        var expanded by remember { mutableStateOf(false) }
        Text(label,color=t.fg,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(99.dp))
                .background(Color(color)).semantics { contentDescription="Edit " + label }
                .clickable { expanded=!expanded })
            Field(hex, "#RRGGBB", t, Modifier.weight(1f)) { entered ->
                hex = entered.take(7)
                if (Regex("^#[0-9A-Fa-f]{6}$").matches(hex))
                    change(android.graphics.Color.parseColor(hex))
            }
        }
        if(expanded) {
            val hsv=FloatArray(3)
            android.graphics.Color.colorToHSV(color,hsv)
            ValueSlider("Brightness",(hsv[2]*255).toInt(),255,t) {
                change(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0],hsv[1],it/255f)))
            }
            ValueSlider("Hue",hsv[0].toInt(),359,t) {
                change(android.graphics.Color.HSVToColor(floatArrayOf(it.toFloat(),1f,hsv[2])))
            }
        }
    }
    // Pure native designer control. Uses the same neutral pills, search field,
    // and OLED/white colors as the locked interface. Never invent CORE pixels.
    @Composable
    private fun PalettePicker(label: String, value: Int, t: Tone, onSelect: (Int) -> Unit) {
        var browsing by rememberSaveable(label) { mutableStateOf(false) }
        var search by rememberSaveable(label) { mutableStateOf("") }
        fun sourcePalette(id: Int): NativePalette {
            val authoritative = if (paletteLoadedPresent.value &&
                paletteLoadedSlot.intValue in 0..127 &&
                id == 200 - paletteLoadedSlot.intValue &&
                paletteLoadedRevision.longValue >= 0L) paletteLoadedStops.value else null
            return NativePaletteEngine.lookup(project.raw(), id,
                if (prefs.contains("foreground")) prefs.getInt("foreground",0) else null,
                if (prefs.contains("background")) prefs.getInt("background",0) else null,
                authoritative)
        }
        val chosen = sourcePalette(value)
        Caption(label + " · " + chosen.name + " (#" + chosen.id + ")", t)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaletteSwatch(chosen, t)
            Pill(if (browsing) "Close palettes" else "Browse palettes", t) {
                browsing = !browsing
            }
        }
        if (browsing) {
            Field(search, "Search palette name or ID", t) { search = it.take(64) }
            val matching = remember(search, revision.intValue) {
                (0..NativePaletteEngine.MAX_ID).filter { id ->
                    val name = NativePaletteEngine.lookup(project.raw(), id).name
                    name.contains(search.trim(), ignoreCase = true) ||
                        id.toString() == search.trim()
                }
            }
            LazyColumn(Modifier.fillMaxWidth().height(228.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(matching, key = { it }) { id ->
                    val palette = sourcePalette(id)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(palette.name + " · " + id, color = t.fg, fontSize = 13.sp,
                            maxLines = 1, modifier = Modifier.weight(1f))
                        PaletteSwatch(palette, t)
                        Pill(if (value == id) "Selected" else "Select", t, value == id) {
                            onSelect(id)
                            browsing = false
                        }
                    }
                }
            }
        }
        Caption("Only palettes with supplied fixed RGB stops show a gradient. " +
            "Unknown or dynamic palettes show Preview unavailable; the LED strip " +
            "still requires an actual CORE render frame.", t)
    }
    @Composable
    private fun PaletteSwatch(palette: NativePalette, t: Tone) {
        val stops = palette.stops
        if (stops == null) {
            Text("Preview unavailable", color = t.muted, fontSize = 11.sp,
                maxLines = 1)
        } else {
            Canvas(Modifier.width(92.dp).height(27.dp)
                .clip(RoundedCornerShape(12.dp)).background(t.raised)) {
                drawRect(brush = Brush.horizontalGradient(*stops.toTypedArray()))
            }
        }
    }

    @Composable
    private fun PixelStrip(t: Tone, segments: List<Pair<Int, Color>>) {
        val length = segments.sumOf { it.first.coerceAtLeast(0) }.coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(12.dp))
            .background(t.raised)) {
            var used = 0f
            segments.forEach { (pixels, color) ->
                val width = size.width * pixels.coerceAtLeast(0) / length
                if (width > 0f) {
                    drawLine(color,
                        Offset(used + 1f, size.height * 0.5f),
                        Offset((used + width - 1f).coerceAtLeast(used + 1f),
                            size.height * 0.5f),
                        strokeWidth = size.height * 0.75f)
                }
                used += width
            }
        }
    }
    @Composable
    private fun EmptyLightingPreview(t: Tone) {
        // An unlit preview remains visible before zones or a CORE frame exist.
        // Neutral dots are UI placeholders, never simulated effect output.
        Canvas(Modifier.fillMaxWidth().height(96.dp)
            .clip(RoundedCornerShape(16.dp)).background(t.raised)) {
            val pitch=size.width/30f
            val rowPitch=size.height/3f
            for(i in 0 until 90){
                val center=Offset((i%30+0.5f)*pitch,(i/30+0.5f)*rowPitch)
                drawCircle(t.muted.copy(alpha=0.10f),radius=7.5f,center=center)
                drawCircle(t.muted.copy(alpha=0.38f),radius=3.5f,center=center)
            }
        }
    }

    @Composable
    private fun ZoneDotPreview(t: Tone, count: Int, reverse: Boolean) {
        // Neutral, indexed LED-address preview. Never invent effect animation.
        val dots = count.coerceIn(0, 30)
        Canvas(Modifier.fillMaxWidth().height(34.dp)
            .clip(RoundedCornerShape(99.dp)).background(t.raised)) {
            val pitch = size.width / 31f
            for(i in 0 until dots){
                val x = (if (reverse) 30-i else i) * pitch + pitch/2f
                val center = Offset(x,size.height/2f)
                drawCircle(t.fg.copy(alpha = 0.10f),radius=8f,center=center)
                drawCircle(t.fg.copy(alpha = 0.66f),radius=4.2f,center=center)
            }
        }
    }

    private fun rolePixelColor(role: String): Color = when(role) {
        "park_brake", "parking", "brake" -> Color(0xFFEE3939)
        "left_turn", "right_turn" -> Color(0xFFFFB300)
        "reverse" -> Color.White
        "aux1", "aux2", "aux3" -> Color(0xFFB083F5)
        "decorative" -> Color(0xFF9D9D9D)
        else -> Color(0xFF333333)
    }

    @Composable
    private fun HomePage(t: Tone, changePage: (Int) -> Unit) {
        val connectionPhase = remember(bleMessage.value) { ble.connectionPhase().replaceFirstChar { it.uppercase() } }
        Title("Home", t)
        stopNotice.value?.let { Caption(it,t) }
        Panel(t) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Connection", color = t.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.clip(RoundedCornerShape(99.dp)).background(t.raised)
                    .padding(horizontal=12.dp,vertical=5.dp)) {
                    Text(connectionPhase,color=t.muted,fontSize=11.sp,lineHeight=14.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                UiIcon("bluetooth",t.muted)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("OpenTail Controller", color = t.fg, fontSize = 14.sp)
                    Caption(connectionPhase, t)
                }
                Pill("Connect", t, strong=true) {
                    if(ble.isConnected()) ble.authorizeOrPair()
                    else { foundDevices.clear(); ble.scanHeadless() }
                }
            }
            // Discovered choices disappear while a controller is connected.
            if (!ble.isConnected()) foundDevices.forEach { (address, label) ->
                Pill(label + " · Connect", t) { ble.connectFoundDevice(address) }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.raised))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                UiIcon("shield",t.muted)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Controller access", color = t.fg, fontSize = 14.sp)
                    Caption(ble.ownerAccessStatus(), t)
                }
                Pill("Set PIN", t, enabled=ble.canControl()) { ble.promptOwnerPin() }
            }
        }
        EffectsPreview(t, selectedEffect.intValue, animateOffline=true)
    }
    private fun capturePreviewFrame() {
        if(!foregroundActivity.value || offlinePreview.value || previewPaused.value || !ble.canCaptureFrame()) return
        if(ble.captureFrame(captureOutput.intValue)) {
            pendingFrameRevision=frameRevision
            pendingFrameOutput=captureOutput.intValue
            // Keep the last failure visible while an opportunistic retry is in flight.
            if (captureMessage.value == "CORE frame not captured" ||
                captureMessage.value == "CORE render snapshot not captured")
                captureMessage.value="Capturing CORE frame"
        }
    }
    @Composable
    private fun EffectsPreview(t: Tone, effect: Int, animateOffline: Boolean = false, settingsOverride: IntArray? = null) {
        // Reference dimensions are logical UI pixels (dp), independent of
        // display density. Never substitute design colors for CORE telemetry.
        val connection = bleMessage.value.let { ble.canCaptureFrame() }
        val localRevision = revision.intValue
        // Preference changes invalidate local settings independently of CORE
        // capture invalidation. In particular, scoped Speed never goes stale.
        var settingsRevision by remember { mutableIntStateOf(0) }
        DisposableEffect(effect) {
            val observer = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key?.startsWith("wled.${effect}.") == true ||
                    key in setOf("foreground","background","speed","intensity","brightness","paletteId"))
                    settingsRevision++
            }
            prefs.registerOnSharedPreferenceChangeListener(observer)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(observer) }
        }
        val storedSettings = remember(effect, frameRevision, settingsRevision) {
            OfflinePreviewSettings.read(effect) { key, fallback -> prefs.getInt(key,fallback) }
        }
        val settings = settingsOverride ?: storedSettings
        // Snapshot tertiary alongside the six existing renderer values,
        // never query SharedPreferences from within the 30-capsule draw.
        val showThird = remember(effect,settingsRevision,frameRevision) {
            when {
                prefs.contains("wled.${effect}.color2") ->
                    prefs.getInt("wled.${effect}.color2",0xff000000.toInt())
                prefs.contains("wled.${effect}.accent") ->
                    prefs.getInt("wled.${effect}.accent",0xff000000.toInt())
                else -> null
            }
        }
        val thirdSnapshot = if(settingsOverride != null)
            settingsOverride.getOrNull(6)?.takeUnless { it == Int.MIN_VALUE }
            else showThird
        // The selected O1/O2 preview has a distinct renderer and phase clock.
        // These are phone-only visual frames, never physical GPIO telemetry.
        val outputId = captureOutput.intValue
        val renderer = remember(effect,offlineReplay.intValue,outputId) {
            OfflineCoreRenderer(effect,30)
        }
        DisposableEffect(renderer) { onDispose { renderer.close() } }
        val localSketch = animateOffline && renderer.available()
        // Read custom gradient stops exactly; no invented palette colors.
        val customStops = remember(settings[5],localRevision,paletteLoadedStops.value,
            paletteLoadedPresent.value,paletteLoadedSlot.intValue) {
            val id=settings[5]
            if(id !in 73..255) null else {
                val verified=if(paletteLoadedPresent.value && id==200-paletteLoadedSlot.intValue)
                    paletteLoadedStops.value else null
                if(verified!=null) runCatching { NativePaletteV3.stops(verified) }.getOrNull()
                else runCatching {
                    val raw=JSONObject(project.exportJson()).optJSONObject("palettePreviews")?.optJSONArray(id.toString())
                    if(raw==null || raw.length() !in 2..NativePaletteV3.STOPS_MAX) null
                    else ByteArray(raw.length()*4) { index ->
                        val value=(raw.getJSONArray(index/4).get(index%4) as? Number)?.toDouble()
                            ?: error("Non-numeric palette stop")
                        require(value.isFinite() && value in 0.0..255.0 && value % 1.0 == 0.0)
                        value.toInt().toByte()
                    }.also { NativePaletteV3.validateStops(it) }
                }.getOrNull()
            }
        }
        val localColors = remember(effect,offlineReplay.intValue,outputId) {
            mutableStateOf<IntArray?>(null)
        }
        val localRenderAvailable = remember(effect,offlineReplay.intValue,outputId) {
            mutableStateOf(true)
        }
        val localClock = remember(effect,offlineReplay.intValue,outputId) {
            PreviewFrameClock()
        }
        val currentSettings by rememberUpdatedState(settings)
        val currentThird by rememberUpdatedState(thirdSnapshot)
        val currentStops by rememberUpdatedState(customStops)
        val selectedRendererPalette = OfflinePreviewPalettePolicy.rendererId(effect,settings[5])
        val rendererPalette = OfflinePreviewPalettePolicy.availableRendererId(
            selectedRendererPalette, customStops != null)
        val currentPalette by rememberUpdatedState(rendererPalette)
        val selectedOutput = outputs[outputId]
        val actualOutputPixels by rememberUpdatedState(
            selectedOutput?.optInt("pixels",0)?.coerceAtLeast(0) ?: 0)
        val actualOutputZones by rememberUpdatedState(
            selectedOutput?.optJSONArray("zones")?.length() ?: 0)
        val hasMicPermission = microphonePermissionRevision.let {
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        val needsMic = localSketch && effect==185 && foregroundActivity.value && !previewPaused.value
        DisposableEffect(needsMic,hasMicPermission,foregroundEpoch.intValue) {
            if(needsMic) {
                if(hasMicPermission) localMicrophone.start()
                else if(!microphonePermissionRequested) {
                    microphonePermissionRequested=true
                    microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
                }
            }
            onDispose { if(needsMic) localMicrophone.stop() }
        }
        // Native frame stepping happens ONCE per vsync, off the Compose draw
        // callback. Recomposition can redraw a cached frame but cannot advance
        // native particles, phases or second-output clocks twice.
        LaunchedEffect(localSketch,effect,offlineReplay.intValue,outputId,
            foregroundActivity.value,previewPaused.value) {
            if (!localSketch || !foregroundActivity.value || previewPaused.value) {
                localClock.suspendTimestamp()
                return@LaunchedEffect
            }
            while (true) {
                val sample=withFrameNanos { now -> localClock.onFrame(now) }
                if (!sample.advance) continue
                val params=currentSettings.copyOf()
                val third=currentThird
                val stops=currentStops
                val palette=currentPalette
                val audio=if(effect==185)localMicrophone.latest() else null
                val pixels=IntArray(30)
                val nativeStep=withContext(Dispatchers.Default) {
                    val started=System.nanoTime()
                    val ok=renderer.render(sample.elapsedMs,sample.frameMs,
                        params[2],params[3],params[4],palette,params[0],params[1],
                        third ?: 0xff000000.toInt(),third != null,
                        stops,audio?.get(0) ?: 0f,audio?.get(1) ?: 0f,
                        audio!=null,pixels)
                    ok to ((System.nanoTime()-started)/1_000L)
                }
                if(!currentCoroutineContext().isActive)return@LaunchedEffect
                localRenderAvailable.value=nativeStep.first
                localColors.value=if(nativeStep.first)pixels else null
                // Debug-only diagnostic cadence; no UI, BLE, NVS or GPIO effects.
                // O1 and O2 report independently, including variable zone sizes.
                if(localClock.acceptedFrames()%120==0)
                    android.util.Log.d("OpenTailPreview",
                        "output=${outputId+1} zones=$actualOutputZones " +
                        "configuredPixels=$actualOutputPixels samplePixels=30 " +
                        "frames=${localClock.acceptedFrames()} " +
                        "missedVsync=${localClock.skippedFrames()} " +
                        "frameMs=${sample.frameMs} nativeUs=${nativeStep.second}")
            }
        }
        // Separate honest CORE telemetry from the saved design / read-only
        // CORE output profile. A fresh installation has an empty local project;
        // an idle renderer is black even when all hardware zones are configured.
        // The approved 30 capsules must not silently become colorless in either
        // case. Static configured roles are NOT presented as live FX frames.
        val projectPaint = remember(localRevision,offlinePreview.value) {
            if(offlinePreview.value) runCatching { ExactLedFrame.fromProjectModel(project) }.getOrNull() else null
        }
        val actualFrame = coreFrame.value
        val hasLiveColors = remember(actualFrame) { actualFrame != null &&
            (0 until actualFrame.size()).any { actualFrame.colorAt(it) and 0xffffff != 0 } }
        val hasProjectColors = remember(projectPaint) { projectPaint != null &&
            (0 until projectPaint.size()).any { projectPaint.colorAt(it) and 0xffffff != 0 } }
        val frame = when {
            offlinePreview.value && hasProjectColors -> projectPaint
            offlinePreview.value -> null
            hasLiveColors -> actualFrame
            else -> null
        }
        val readback = outputs[captureOutput.intValue]
        val configuredZones = readback?.optJSONArray("zones")
        val configuredPixels = readback?.optInt("pixels",0)?.coerceAtLeast(0) ?: 0
        val useConfiguredColors = !offlinePreview.value && frame == null && configuredPixels > 0 &&
            configuredZones != null && configuredZones.length() > 0
        // Phone animation is local even while connected. Controller snapshots
        // are optional, manual diagnostics and never an automatic BLE loop.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(t.surface).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("LED PREVIEW",color=t.muted,fontSize=11.sp,lineHeight=14.sp)
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                val columns = 30
                val gap=3.dp.toPx()
                val capsuleWidth=(size.width-gap*(columns-1))/columns
                val pitch=capsuleWidth+gap
                val capsuleHeight = 24.dp.toPx()
                // Draw only immutable frame snapshots. Drawing is never a
                // timing tick, never a JNI render, and never a BLE read.
                val drawnPixels=localColors.value
                val localRendered=localSketch && drawnPixels != null
                for (col in 0 until columns) {
                    val sample = if (frame != null && frame.size() > 0)
                        col * (frame.size() - 1) / (columns - 1) else -1
                    // Physical output configuration is a *static authoring*
                    // preview, never invented LED telemetry or renderer RGB.
                    val configuredSample = if (useConfiguredColors)
                        col * (configuredPixels - 1) / (columns - 1) else -1
                    var configuredColor = t.raised
                    if (configuredSample >= 0 && configuredZones != null) {
                        var cursor = 0
                        for (i in 0 until configuredZones.length()) {
                            val zone = configuredZones.optJSONObject(i) ?: continue
                            cursor += zone.optInt("pixels",0).coerceAtLeast(0)
                            if (configuredSample < cursor) {
                                configuredColor = rolePixelColor(zone.optString("role","off"))
                                break
                            }
                        }
                    }
                    val color = if (localSketch) {
                        if(localRendered) Color(drawnPixels!![col]) else t.raised
                    } else if (sample >= 0) Color(frame!!.colorAt(sample))
                        else configuredColor
                    drawRoundRect(color,
                        topLeft = Offset(col * pitch, 0f),
                        size = androidx.compose.ui.geometry.Size(capsuleWidth, capsuleHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(capsuleWidth / 2f))
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(when {
                    effect < 0 && animateOffline -> "No effect selected"
                    localSketch && localRenderAvailable.value -> "Local effect preview"
                    localSketch -> "Offline animation unavailable"
                    animateOffline && (offlinePreview.value || !ble.canControl()) ->
                        "Offline animation unavailable"
                    captureError.value != null && !offlinePreview.value ->
                        CorePreviewEvidence.label(null,captureError.value,
                            useConfiguredColors || frame?.origin == ExactLedFrame.Origin.PROJECT)
                    actualFrame != null && !offlinePreview.value -> CorePreviewEvidence.label(
                        actualFrame,captureMessage.value,useConfiguredColors || frame?.origin == ExactLedFrame.Origin.PROJECT)
                    useConfiguredColors -> "Configured zone colors"
                    offlinePreview.value && hasProjectColors -> "Project pixel colors"
                    offlinePreview.value -> "Offline design preview"
                    else -> CorePreviewEvidence.label(null,captureMessage.value,false)
                }, Modifier.weight(1f),color=t.muted,fontSize=14.sp)
                Box(Modifier.size(24.dp).semantics { contentDescription="Refresh LED preview" }
                    .clickable { if(animateOffline) offlineReplay.intValue++ else capturePreviewFrame() },contentAlignment=Alignment.Center) { UiIcon("refresh",t.muted) }
                Box(Modifier.size(24.dp).semantics { contentDescription=if(previewPaused.value) "Resume LED preview" else "Pause LED preview" }
                    .clickable { previewPaused.value=!previewPaused.value },contentAlignment=Alignment.Center) {
                    UiIcon(if(previewPaused.value) "play" else "pause",t.muted)
                }
            }
        }
    }

    @Composable
    private fun ShowModesPage(t: Tone) {
        Title("Show Modes", t)
        var view by rememberSaveable { mutableStateOf("Effects") }
        var query by rememberSaveable { mutableStateOf("") }
        // Legacy saved selections may refer to Auto Events-only transitions.
        // Do not surface those in the general Show Modes editor.
        val effect = selectedEffect.intValue.takeUnless { NativeEffectCatalog.autoEventOnly(it) } ?: 0
        var speed by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("speed", 128)) }
        var intensity by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("intensity", 128)) }
        var brightness by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("brightness", 160)) }
        var foreground by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("foreground", -1)) }
        var background by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("background", 0xff000000.toInt())) }
        var accent by rememberSaveable(projectLoadRevision.intValue) { mutableIntStateOf(prefs.getInt("accent", -1)) }
        var paletteId by rememberSaveable(projectLoadRevision.intValue) {
            mutableIntStateOf(prefs.getInt("paletteId", 0).coerceIn(0, NativePaletteEngine.MAX_ID))
        }
        var chosen by rememberSaveable(projectLoadRevision.intValue) {
            mutableIntStateOf(effect)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Pill("Play", t, enabled=chosen >= 0, strong=true) { playShowMode(chosen) }
            Pill("Stop", t) { stopControllerShow() }
        }
        Caption(showModeNotice.value, t)
        EffectsPreview(t, if(chosen >= 0) chosen else -1, animateOffline=true)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("Effects", "Presets", "Sequences").forEach { tab ->
                Box(Modifier.weight(1f)) { Pill(tab,t,view==tab) { view=tab } }
            }
        }
        when(view) {
            "Effects" -> {
                // Owner-approved standalone native editor. Do not reintroduce
                // generic search/list controls or replace the six-screen shell.
                LaunchedEffect(effect) {
                    // Explicit preset import/selection updates the editor only
                    // when the authoritative selected effect actually changes.
                    if (selectedEffect.intValue != chosen && chosen >= 0)
                        chosen = selectedEffect.intValue
                }
                ApprovedWledEffectsEditor(
                    selectedId = chosen.takeIf { it >= 0 },
                    effectOptions = NativeEffectCatalog.generalEffects(),
                    prefs = prefs,
                    livePaletteChoices = !offlinePreview.value && ble.canControl(),
                    verifiedCustomPaletteId = if(paletteLoadedPresent.value &&
                        paletteLoadedSlot.intValue in 0..127 &&
                        paletteLoadedRevision.longValue >= 0L) 200-paletteLoadedSlot.intValue else -1,
                    paletteFor = { id ->
                        val verified = if(paletteLoadedPresent.value &&
                            paletteLoadedSlot.intValue in 0..127 &&
                            id == 200 - paletteLoadedSlot.intValue &&
                            paletteLoadedRevision.longValue >= 0L)
                            paletteLoadedStops.value else null
                        NativePaletteEngine.lookup(project.raw(), id,
                            if (prefs.contains("foreground")) prefs.getInt("foreground",0) else null,
                            if (prefs.contains("background")) prefs.getInt("background",0) else null,
                            verified,
                            if (prefs.contains("wled.${chosen}.color2"))
                                prefs.getInt("wled.${chosen}.color2",0)
                            else if (prefs.contains("accent")) prefs.getInt("accent",0) else null)
                    },
                    onSelected = { id ->
                        queuedShowPlayEffect=null
                        val outgoing = prefs.edit()
                        OfflinePreviewSettings.snapshot(prefs.getInt("effectId",-1),
                            { key,fallback -> prefs.getInt(key,fallback) },
                            { key,value -> outgoing.putInt(key,value); Unit })
                        outgoing.apply()
                        if(id == null) {
                            chosen = -1
                            selectedEffect.intValue = -1
                            prefs.edit().putInt("effectId",-1).apply()
                            if(!offlinePreview.value && ble.canControl()) {
                                livePreview.stop()
                                liveArmed.value = false
                            }
                        } else {
                            chosen = id
                            selectedEffect.intValue = id
                            // Resolve the incoming effect before changing the legacy owner ID.
                            // Missing values must not inherit the outgoing effect's colors.
                            val incoming = OfflinePreviewSettings.read(id) { key, fallback ->
                                prefs.getInt(key,fallback)
                            }
                            val editor = prefs.edit().putInt("effectId",id)
                            listOf("foreground","background","speed","intensity","brightness","paletteId")
                                .forEachIndexed { index,key ->
                                    val scoped = "wled.${id}." + (if(key=="paletteId")"palette" else key)
                                    editor.putInt(key,incoming[index]).putInt(scoped,incoming[index])
                                }
                            val incomingAccent = prefs.getInt("wled.${id}.color2",
                                prefs.getInt("wled.${id}.accent",0xffffffff.toInt()))
                            editor.putInt("accent",incomingAccent)
                            editor.apply()
                            previewCurrentEffect(id)
                        }
                    },
                    onParam = { id,key,value ->
                        if(ShowSelectionGate.isCurrent(id,selectedEffect.intValue)){
                        val edit = prefs.edit().putInt("wled.${id}.${key}",value)
                        if(key in setOf("speed","intensity","brightness"))
                            edit.putInt(key,value)
                        edit.apply()
                        if(key in setOf("speed","intensity","brightness"))
                            previewCurrentEffect(id)
                        else invalidateCoreFrame()
                        }
                    },
                    onColor = { id,slot,rgb ->
                        if(ShowSelectionGate.isCurrent(id,selectedEffect.intValue)){
                        val key = when(slot) { 0->"foreground";1->"background";else->"accent" }
                        prefs.edit().putInt("wled.${id}.color${slot}",rgb)
                            .putInt("wled.${id}.${key}",rgb)
                            .putInt(key,rgb).apply()
                        // All three roles are renderer-owned. Third RGB is
                        // capability-gated before BLE, never silently dropped.
                        previewCurrentEffect(id)
                        }
                    },
                    onPalette = { id,selected ->
                        if(ShowSelectionGate.isCurrent(id,selectedEffect.intValue)){
                        prefs.edit().putInt("wled.${id}.palette",selected)
                            .putInt("paletteId",selected).apply()
                        Log.i("OT_PALETTE","selected effect="+id+" palette="+selected+
                            " offline="+offlinePreview.value)
                        previewCurrentEffect(id)
                        }
                    }
                )
            }
            "Presets" -> PresetsPage(t)
            "Sequences" -> SequencePage(t,effect)
        }
    }
    private fun effectLabel(id: Int): String = when(id) {
        -1 -> "No effect selected"
        9 -> "Rainbow Show"
        32769 -> "Materialize"
        else -> NativeEffectCatalog.byId(id).name
    }

    @Composable
    private fun SequencePage(t: Tone, selectedEffect: Int) {
        // NativeProject contains plain JSON, not Compose State: read the
        // revision here so toggles and per-step palette saves redraw this
        // editor even when its stable parameters have not changed.
        val modelRevision = revision.intValue
        val steps = remember(modelRevision) { project.sequence() }
        val opts = remember(modelRevision) { project.sequenceOptions() }
        var editingStep by remember { mutableIntStateOf(-1) }
        var editedDuration by remember { mutableStateOf("") }
        var editingPaletteStep by remember { mutableIntStateOf(-1) }
        if (sequenceMessage.value.isNotEmpty()) Caption(sequenceMessage.value, t)
        Panel(t) {
            Caption("Playback settings are saved in the v4 design; they never command CORE.", t)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Shuffle" to "shuffleLoop", "Repeat" to "repeat",
                    "Shared Palette" to "sharedPaletteEnabled").forEach { (name, key) ->
                    val enabled = opts.optBoolean(key, false)
                    Pill(name + (if (enabled) " ✓" else ""), t, enabled) {
                        if (project.updateSequenceOption(key, !enabled)) {
                            sequenceMessage.value = ""
                            refresh()
                        } else sequenceMessage.value = "Could not save sequence options"
                    }
                }
            }
            if (opts.optBoolean("sharedPaletteEnabled", false)) {
                PalettePicker("Shared sequence palette",
                    opts.optInt("sharedPaletteId", 0), t) { id ->
                    if (project.updateSequenceOption("sharedPaletteId", id)) {
                        sequenceMessage.value = ""
                        refresh()
                    } else sequenceMessage.value = "Could not save shared palette"
                }
                Caption("Shared palette applies to compatible steps when the sequence is " +
                    "deployed. Disabling it restores each step's saved palette.", t)
            }
        }
        Panel(t) {
            Title("Sequence designer", t)
            Caption("Locally saved. No BLE commands are sent.", t)
            Pill("+ Add selected effect", t, true) {
                if (steps.length() < NativeProject.MAX_SEQUENCE) {
                    val edited = sequenceList()
                    edited.add(JSONObject().put("fx", NativeEffectCatalog.byId(selectedEffect).name)
                        .put("ms", 1500)
                        .put("settings", JSONObject()
                            .put("pal", prefs.getInt("paletteId", 0).coerceIn(0, 255))))
                    updateSequence(edited)
                }
            }
        }
        for (i in 0 until steps.length()) {
            val item = steps.optJSONObject(i) ?: continue
            Panel(t) {
                val storedPalette = item.optJSONObject("settings")?.optInt("pal", 0) ?: 0
                val effectivePalette = NativePaletteEngine.effectiveStepPalette(
                    storedPalette, opts.optBoolean("sharedPaletteEnabled", false),
                    opts.optInt("sharedPaletteId", 0))
                Text(item.optString("fx") + " · " + formatDurationSeconds(item.optInt("ms", 1500)), color = t.fg)
                Caption("Palette preference · " +
                    NativePaletteEngine.lookup(project.raw(), effectivePalette).name +
                    " (#" + effectivePalette + ") · applies to palette-compatible effects", t)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Pill("↑", t) {
                        editingStep = -1; editingPaletteStep = -1; moveSequence(i, -1)
                    }
                    Pill("↓", t) {
                        editingStep = -1; editingPaletteStep = -1; moveSequence(i, 1)
                    }
                    Pill("Duplicate", t) {
                        editingStep = -1; editingPaletteStep = -1; duplicateSequence(i)
                    }
                    Pill("Edit time", t) {
                        editingPaletteStep = -1
                        editingStep = i
                        editedDuration = BigDecimal.valueOf(item.optInt("ms", 1500).toLong(), 3).stripTrailingZeros().toPlainString()
                    }
                    Pill("Palette", t) {
                        editingStep = -1
                        editingPaletteStep = if (editingPaletteStep == i) -1 else i
                    }
                    Pill("Remove", t) {
                        editingStep = -1; editingPaletteStep = -1; removeSequence(i)
                    }
                }
                if (editingPaletteStep == i) {
                    val configured = item.optJSONObject("settings")?.optInt("pal", 0) ?: 0
                    PalettePicker("Step " + (i + 1) + " palette", configured, t) { id ->
                        val edited = sequenceList()
                        val settings = edited[i].optJSONObject("settings")
                            ?: JSONObject().also { edited[i].put("settings", it) }
                        settings.put("pal", id)
                        updateSequence(edited)
                    }
                    if (opts.optBoolean("sharedPaletteEnabled", false)) {
                        Caption("Shared palette is active; step palette remains saved " +
                            "and returns when the shared option is off.", t)
                    }
                }
            }
        }
        if (editingStep in 0 until steps.length()) {
            AlertDialog(containerColor=t.surface, onDismissRequest = { editingStep = -1 },
                title = { Text("Edit sequence duration") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Caption("0.05–600 seconds. Editable before saving to the design.", t)
                        Field(editedDuration, "Duration in seconds", t) {
                            editedDuration = it.filter { c -> c.isDigit() || c == '.' }.take(10)
                        }
                    }
                },
                confirmButton = { Pill("Save", t, true) {
                    val ms = runCatching {
                        BigDecimal(editedDuration).movePointRight(3).intValueExact()
                    }.getOrNull()
                    if (ms != null && ms in 50..600000) {
                        val updated = sequenceList()
                        updated[editingStep].put("ms", ms)
                        if (updateSequence(updated)) editingStep = -1
                    }
                } },
                dismissButton = { Pill("Cancel", t) { editingStep = -1 } })
        }
    }
    private fun formatDurationSeconds(ms: Int): String =
        BigDecimal.valueOf(ms.toLong(), 3).stripTrailingZeros().toPlainString() + " seconds"

    private fun sequenceList(): MutableList<JSONObject> =
        (0 until project.sequence().length()).mapNotNull {
            project.sequence().optJSONObject(it)?.let { entry -> JSONObject(entry.toString()) }
        }.toMutableList()
    private fun updateSequence(list: List<JSONObject>): Boolean {
        val arr = JSONArray(); list.forEach { arr.put(it) }
        val saved = project.setSequence(arr)
        if (saved) {
            sequenceMessage.value = ""
            refresh()
        } else sequenceMessage.value = "Could not save sequence; previous design retained"
        return saved
    }
    private fun moveSequence(i: Int, delta: Int) {
        val list = sequenceList()
        val destination = i + delta
        if (i in list.indices && destination in list.indices) {
            val step = list.removeAt(i); list.add(destination, step); updateSequence(list)
        }
    }
    private fun duplicateSequence(i: Int) {
        val list = sequenceList()
        if (i in list.indices && list.size < NativeProject.MAX_SEQUENCE) {
            list.add(i + 1, JSONObject(list[i].toString())); updateSequence(list)
        }
    }
    private fun removeSequence(i: Int) {
        val list = sequenceList()
        if (i in list.indices) { list.removeAt(i); updateSequence(list) }
    }
    @Composable
    private fun PresetsPage(t: Tone) {
        // Plain JSONObject/JSONArray is not observable Compose state.
        // Always consume the committed revision here, not only in the shell.
        val modelRevision = revision.intValue
        val presets = remember(modelRevision) { JSONArray(project.presets().toString()) }
        var pendingLoad by remember { mutableIntStateOf(-1) }
        var presetStatus by remember { mutableStateOf("") }
        var renamePreset by remember { mutableIntStateOf(-1) }
        var renameText by remember { mutableStateOf("") }
        var deletePreset by remember { mutableIntStateOf(-1) }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Presets",Modifier.weight(1f),color=t.fg,fontSize=16.sp,fontWeight=FontWeight.Bold)
            Pill("+ Add", t) {
                if (presets.length() < NativeProject.MAX_PRESETS) {
                    // Presets store the design only, not recursive copies of
                    // the entire preset library (which grow on every save).
                    val snapshot = JSONObject(project.exportJson())
                    snapshot.put("savedPresets", JSONArray())
                    val updated = JSONArray(presets.toString())
                    // Effects editor values live in SharedPreferences, not the
                    // Studio v4 document. Store them alongside the document.
                    val effectSettings=JSONObject()
                    for(key in listOf("speed","intensity","brightness","foreground","background","accent","paletteId")) {
                        val fallback=when(key) {
                            "speed","intensity" -> 128
                            "brightness" -> 160
                            "foreground","accent" -> -1
                            "background" -> 0xff000000.toInt()
                            else -> 0
                        }
                        effectSettings.put(key,prefs.getInt(key,fallback))
                    }
                    val editorSettings=JSONObject()
                    val prefix="wled.${selectedEffect.intValue}."
                    for((key,value) in prefs.all) {
                        if(key.startsWith(prefix) && value is Int) editorSettings.put(key,value)
                    }
                    updated.put(JSONObject().put("name", "Preset " + (presets.length() + 1))
                        .put("studio", snapshot.toString()).put("fxId",selectedEffect.intValue)
                        .put("effectName",effectLabel(selectedEffect.intValue))
                        .put("effectSettings",effectSettings)
                        .put("effectEditorSettings",editorSettings))
                    if (project.setPresets(updated)) {
                        presetStatus = "Preset saved locally"
                        refresh()
                    } else presetStatus = "Could not save preset"
                }
            }
        }
        if (presetStatus.isNotEmpty()) Caption(presetStatus, t)
        for (i in 0 until presets.length()) {
            val p = presets.optJSONObject(i) ?: continue
            Panel(t) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { pendingLoad = i }) {
                        Text(p.optString("name", "Preset"), color = t.fg,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        if(p.has("effectName")) Caption(p.optString("effectName"),t)
                    }
                    IconAction("Rename preset", "edit", t) {
                        renamePreset = i; renameText = p.optString("name", "Preset")
                    }
                    IconAction("Delete preset", "delete", t) { deletePreset = i }
                }
                if(renamePreset == i) {
                    Field(renameText, "Preset name", t) { renameText = it }
                    Pill("Done", t) {
                        if(renameText.trim().isNotEmpty()) {
                            val next = JSONArray(presets.toString())
                            next.getJSONObject(i).put("name", renameText.trim())
                            if(project.setPresets(next)) { renamePreset = -1; refresh() }
                            else presetStatus = "Could not rename preset"
                        }
                    }
                }
            }
        }
        if(deletePreset in 0 until presets.length()) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { deletePreset = -1 },
            title = { Text("Delete preset?") },
            text = { Text(presets.optJSONObject(deletePreset)?.optString("name").orEmpty()) },
            confirmButton = { Pill("Delete", t) {
                val next = JSONArray()
                for(j in 0 until presets.length()) if(j != deletePreset) next.put(presets.opt(j))
                if(project.setPresets(next)) { deletePreset = -1; refresh() }
                else presetStatus = "Could not remove preset"
            } }, dismissButton = { Pill("Cancel", t) { deletePreset = -1 } })
        if (pendingLoad in 0 until presets.length()) {
            AlertDialog(containerColor=t.surface, onDismissRequest = { pendingLoad = -1 },
                title = { Text("Replace current design?") },
                text = { Text("Loading this preset replaces the settings in your local project. Export a backup to keep a copy.") },
                confirmButton = { Pill("Load preset", t, true) {
                    val preset=presets.optJSONObject(pendingLoad)
                    val restored = NativePresetRestore.load(project,prefs,preset)
                    presetStatus = if (restored) "Preset loaded on this phone"
                        else "Preset restore failed; previous design retained"
                    if (restored) {
                        if(preset?.has("fxId")==true)
                            selectedEffect.intValue=preset.optInt("fxId",selectedEffect.intValue)
                        refreshLoadedProject()
                    }
                    pendingLoad = -1
                } },
                dismissButton = { Pill("Cancel", t) { pendingLoad = -1 } })
        }
    }
    @Composable
    private fun LightingDirectory(t: Tone) {
        val version=revision.intValue
        val count=remember(version) { project.zoneCount() }
        var query by remember { mutableStateOf("") }
        var expanded by remember { mutableStateOf<String?>(null) }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.SpaceBetween) {
            Text("Local project lights",color=t.fg,fontWeight=FontWeight.SemiBold)
            Pill("+ Add light",t) {
                val place=project.zoneCount()
                if(project.addZoneAt("New light",0,place)) {
                    expanded=project.zone(place)?.optString("id")
                    refresh()
                }
            }
        }
        Caption("Any light, any vehicle. Empty lights stay unassigned at 0 LEDs.",t)
        Field(query,"Search lights or locations",t) { query=it }
        val indices=(0 until count).filter { i ->
            val z=project.zone(i)
            z!=null && listOf("name","assembly","location","lightingType").any { key ->
                z.optString(key,"").contains(query,true)
            }
        }.sortedWith(compareBy({ i:Int -> project.zone(i)?.optString("location","")?.lowercase().orEmpty() },
                               { i:Int -> project.zone(i)?.optString("assembly","")?.lowercase().orEmpty() },
                               { i:Int -> project.zone(i)?.optString("name","")?.lowercase().orEmpty() }))
        var previousLocation:String?=null
        for(i in indices) {
            val z=project.zone(i) ?: continue
            val id=z.optString("id")
            val location=z.optString("location","").ifBlank { "Not yet located" }
            if(previousLocation!=location) {
                Caption(location,t)
                previousLocation=location
            }
            val output=z.optInt("physicalOutput",-1)
            val section=z.optInt("physicalSection",-1)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(t.raised).padding(10.dp),
                verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Row(Modifier.fillMaxWidth().clickable { expanded=if(expanded==id) null else id },
                    verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(z.optString("name"),color=t.fg,fontWeight=FontWeight.SemiBold)
                        Caption(listOf(z.optString("assembly",""),z.optString("lightingType",""))
                            .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Uncategorized" }+
                            " · "+z.optInt("length",0)+" LEDs"+
                            (if(output in 0..1) " · O"+(output+1) else " · Unassigned"),t)
                    }
                    UiIcon(if(expanded==id)"up" else "down",t.muted)
                }
                if(expanded==id) {
                    Field(z.optString("name"),"Light / zone name",t) { value ->
                        if(value.trim().isNotEmpty() &&
                            project.editZone(id,value,z.optInt("length",0),
                                z.optBoolean("reverse",false)))refresh()
                    }
                    Field(z.optString("location",""),"Location (any vehicle area)",t) {
                        if(project.updateZoneOrganization(id,"location",it))refresh()
                    }
                    Field(z.optString("assembly",""),"Assembly (headlight, mirror, HVAC...)",t) {
                        if(project.updateZoneOrganization(id,"assembly",it))refresh()
                    }
                    Field(z.optString("lightingType",""),"Function (halo, strobe, backlight...)",t) {
                        if(project.updateZoneOrganization(id,"lightingType",it))refresh()
                    }
                    if(output in 0..1) Pill("Open O"+(output+1)+
                        (if(section>=0) " · Zone "+(section+1) else ""),t) {
                        captureOutput.intValue=output
                        expanded=null
                    }
                    else Caption("Not wired or assigned. Configure its output and zone when installed.",t)
                }
            }
        }
        if(count==0) Caption("No lights yet. Add a light to start with 0 LEDs.",t)
    }

    @Composable
    private fun LayoutPage(t: Tone) {
        val modelRevision = revision.intValue
        val zoneCount = remember(modelRevision) { project.zoneCount() }
        val geometryEpoch = panelGeometryEpoch.intValue
        LaunchedEffect(modelRevision,geometryEpoch,panelGeometryRevision.intValue,
            layoutLiveEditPending.value,captureOutput.intValue) {
            activateLaneState(captureOutput.intValue)
            if(layoutLiveEditPending.value && panelGeometryMapping==null &&
                !panelGeometryCommitRequested && !panelGeometryCancelRequested &&
                ble.canReadPanelPreview()) {
                delay(180)
                if(ble.panelGeometryReady(captureOutput.intValue)) {
                    // Only one BEGIN for each prepared edit; status updates
                    // must not continuously restart a default read/preview.
                    layoutLiveEditPending.value=false
                    startPanelGeometryPreview()
                } else if(!panelGeometryLoadInProgress &&
                    lastAutoGeometryRefresh.intValue!=modelRevision) {
                    lastAutoGeometryRefresh.intValue=modelRevision
                    ble.refreshStalePanelPrerequisite(captureOutput.intValue,false)
                }
            } else if(panelGeometryMapping!=null &&
                !panelGeometryCommitRequested && !panelGeometryCancelRequested) {
                if(captureOutput.intValue==panelGeometryActiveLane) {
                    // Never end another lane's preview as a side effect of
                    // selecting an output or navigating into Show Modes.
                    if(layoutLiveEditPending.value) {
                        delay(180)
                        queuePanelGeometryDraftUpdate()
                        layoutLiveEditPending.value=false
                    }
                } else if(layoutLiveEditPending.value) {
                    panelGeometryMessage.value="Selected output is reconciling its own live Panel v4 mapping."
                }
            }
        }
        // Do not cancel a confirmed volatile Panel mapping on navigation.
        // The top-level shell owns heartbeat/STOP, so Show Modes can play
        // on unsaved live geometry until the user saves or explicitly stops.
        Title("Layout", t)
        EffectsPreview(t, selectedEffect.intValue)
        var editingId by remember(projectLoadRevision.intValue) {
            mutableStateOf<String?>(null) // collapse cards on Layout page entry
        }
        var deleteId by remember { mutableStateOf<String?>(null) }
        var choosingDelete by remember { mutableStateOf(false) }
        var showingUnlinked by remember { mutableStateOf(false) }
        var layoutMessage by remember { mutableStateOf("") }
        val advancedOpen=layoutAdvancedOpen.value
        Panel(t) {
            HardwareOutputEditor(t)
            Pill(if(advancedOpen) "Less" else "More",t,advancedOpen) {
                layoutAdvancedOpen.value=!advancedOpen
            }
            if(advancedOpen) {
            LightingDirectory(t)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Controller / Layout",Modifier.weight(1f),color=t.fg,fontSize=16.sp,fontWeight=FontWeight.Bold)
                if(outputs[0]!=null && outputs[1]!=null) {
                    val savedTotal=PanelV4DraftCodec.savedSelectorPixels(outputs[0])+
                        PanelV4DraftCodec.savedSelectorPixels(outputs[1])
                    Caption(savedTotal.toString()+" saved LEDs",t)
                } else {
                    val lane=captureOutput.intValue
                    Caption("O"+(lane+1)+" · "+PanelV4DraftCodec.savedSelectorPixels(outputs[lane])+" saved LEDs",t)
                }
            }
            if(layoutMessage.isNotEmpty()) Caption(layoutMessage,t)
            // Live mapping/readback starts automatically. An owner can cancel
            // only an active selected output lease, not an unrelated lane.
            if(panelGeometryMapping!=null && panelGeometryActiveLane==captureOutput.intValue) {
                Pill("Cancel live preview",t) { cancelPanelGeometryPreview() }
                Caption(panelGeometryMessage.value,t)
            }
            // One Output → Panel → Zone editor. Reload replaces authoritative
            // values in these cards, without creating a second editor.
            // Keep the original local authoring controls only for unmatched
            // design zones; linked zones are edited inside the cards above.
            // A draft with a new zone is already represented above. The saved
            // v1 readback is not the editing model for duplicate-card checks.
            val draftZoneCount = layoutDraftZoneCounts[captureOutput.intValue]
                ?: (outputs[captureOutput.intValue]?.optJSONArray("zones")?.length() ?: 0)
            val unmatchedCount=(0 until zoneCount).count { localIndex ->
                val z=project.zone(localIndex)
                z!=null && (z.optInt("physicalOutput",-1)<0 ||
                    (z.optInt("physicalOutput",-1)==captureOutput.intValue &&
                     z.optInt("physicalSection",-1) !in 0 until draftZoneCount))
            }
            if(unmatchedCount>0) {
                Pill("Unlinked design zones ($unmatchedCount) " +
                    (if(showingUnlinked) "▲" else "▼"),t,showingUnlinked) {
                    showingUnlinked=!showingUnlinked
                }
            }
            if(showingUnlinked) for(i in 0 until zoneCount) {
                val z=project.zone(i) ?: continue
                if(z.optInt("physicalOutput",-1)>=0 &&
                   z.optInt("physicalOutput",-1)!=captureOutput.intValue) continue
                if(z.optInt("physicalOutput",-1)==captureOutput.intValue &&
                   z.optInt("physicalSection",-1) in 0 until draftZoneCount) continue
                val id=z.optString("id")
                val linkedOutput=z.optInt("physicalOutput",-1)
                val linkedSection=z.optInt("physicalSection",-1)
                val length=z.optInt("length")
                val start=if(linkedOutput<0) z.optInt("start") else
                    (0 until i).mapNotNull { project.zone(it) }
                        .filter { it.optInt("physicalOutput",-1)==linkedOutput }.sumOf { it.optInt("length") }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(t.raised).padding(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { editingId=if(editingId==id) null else id },
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(z.optString("name"),color=t.fg,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                            Caption((if(linkedOutput<0) "Unassigned" else "Output "+(linkedOutput+1))+
                                " · Start $start · $length LEDs",t)
                        }
                        UiIcon(if(editingId==id) "up" else "down",t.muted)
                    }
                    if(editingId==id) {
                        var label by remember(id) { mutableStateOf(z.optString("name")) }
                        var count by remember(id) { mutableStateOf(length.toString()) }
                        var reverse by remember(id) { mutableStateOf(z.optBoolean("reverse")) }
                        var outputOpen by remember(id) { mutableStateOf(false) }
                        var advanced by remember(id) { mutableStateOf(false) }
                        var selectedPixel by remember(id) { mutableIntStateOf(0) }
                        fun applyLiveZone(): Boolean {
                            val n=count.toIntOrNull() ?: return false
                            if(n !in 0..10000 || label.trim().isEmpty()) return false
                            if(!project.editZone(id,label,n,reverse)) {
                                layoutMessage="Could not save zone";return false
                            }
                            layoutMessage="";refresh();return true
                        }
                        Caption("Zone name",t)
                        Field(label,"Zone name",t) { label=it;applyLiveZone() }
                        Caption("Output",t)
                        Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(99.dp))
                            .border(1.dp,t.muted.copy(alpha=0.45f),RoundedCornerShape(99.dp))
                            .clickable { outputOpen=!outputOpen }.padding(horizontal=14.dp),contentAlignment=Alignment.CenterStart) {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text(if(linkedOutput<0) "Unassigned" else "Output "+(linkedOutput+1),Modifier.weight(1f),color=t.fg,fontSize=14.sp)
                                UiIcon("down",t.muted)
                            }
                        }
                        if(outputOpen) Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Pill("Unassigned",t,linkedOutput<0) {
                                if(project.mapZoneToOutputSlot(id,-1,-1)) { refresh();outputOpen=false }
                            }
                            (0..1).forEach { output ->
                                Pill("Output "+(output+1),t,linkedOutput==output) {
                                    val occupied=(0 until project.zoneCount()).mapNotNull { project.zone(it) }
                                        .filter { it.optString("id")!=id && it.optInt("physicalOutput",-1)==output }
                                        .map { it.optInt("physicalSection",-1) }.toSet()
                                    val slot=if(linkedOutput==output) linkedSection else (0..7).firstOrNull { it !in occupied }
                                    if(slot!=null && project.mapZoneToOutputSlot(id,output,slot)) {
                                        refresh();outputOpen=false
                                    } else layoutMessage="Output has no free zone slot"
                                }
                            }
                        }
                        val n=count.toIntOrNull() ?: 0
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            Text("Pixel count",color=t.fg,fontSize=13.sp);Text(n.toString(),color=t.fg,fontSize=13.sp)
                        }
                        CapsuleSlider(n, 0, 10000, t,
                            change={ count=it.toString();applyLiveZone() },
                            finished={ applyLiveZone() })
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            PixelStepPill("−",t) { count=(n-1).coerceAtLeast(0).toString();applyLiveZone() }
                            PixelStepPill("+",t) { count=(n+1).coerceAtMost(10000).toString();applyLiveZone() }
                            Spacer(Modifier.weight(1f))
                            Row(Modifier.clickable { reverse=!reverse;applyLiveZone() },
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Canvas(Modifier.size(20.dp)) {
                                    drawCircle(t.muted.copy(alpha=0.5f),style=Stroke(1.dp.toPx()))
                                    if(reverse) drawCircle(t.fg,radius=size.minDimension*0.3f)
                                }
                                Text("Reverse",color=t.fg,fontSize=14.sp)
                            }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Pill("+ Add",t) {
                                val created = addZoneAfter(i)
                                if (created != null) { editingId=created; layoutMessage="" }
                                else layoutMessage="Could not add zone"
                            }
                            Pill("Remove",t) { deleteId=id }
                        }
                        // Prior exact-pixel authoring remains available in the deeper editor.
                        Pill(if(advanced) "Close pixel editor" else "Pixel editor",t) { advanced=!advanced }
                        if(advanced) {
                            Caption(project.previewZoneOffsets(id, n),t)
                            ZoneDotPreview(t,n,reverse)
                            val activePixel=selectedPixel.coerceIn(0,(n-1).coerceAtLeast(0))
                            if(n==0) Caption("Empty zone · add LEDs to edit individual pixels",t)
                            else {
                                val pixelLimit=n-1
                                ValueSlider("Pixel",activePixel,pixelLimit.coerceAtLeast(1),t) { selectedPixel=it.coerceIn(0,pixelLimit) }
                                PaletteEditor("Pixel "+activePixel,android.graphics.Color.parseColor(project.pixelColor(id,activePixel)),t) { color ->
                                    val hex=String.format("#%06X",color and 0xffffff)
                                    if(project.setPixelColor(id,activePixel,hex)) refresh()
                                }
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Pill("Move ↑",t) { if(project.moveZone(i,i-1)) refresh() }
                                Pill("Move ↓",t) { if(project.moveZone(i,i+1)) refresh() }
                                if(n>0) Pill("Clear pixel",t) { if(project.clearPixelColor(id,activePixel)) refresh() }
                            }
                        }
                    }
                }
            }
            // Empty projects use the single "+ Add zone" control in the
            // Output editor above. No duplicate Add or hardware cards.
            }
        }
        if (choosingDelete) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { choosingDelete = false },
            title = { Text("Choose zone to delete") },
            text = {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0 until project.zoneCount()).forEach { index ->
                        val zone = project.zone(index) ?: return@forEach
                        val id = zone.optString("id")
                        Pill(zone.optString("name"), t) {
                            choosingDelete = false
                            deleteId = id // use existing second-stage confirmation
                        }
                    }
                }
            },
            confirmButton = { Pill("Cancel", t) { choosingDelete = false } })
        deleteId?.let { id ->
            AlertDialog(containerColor=t.surface, onDismissRequest = { deleteId = null }, title = { Text("Remove this zone?") },
                text = { Text("Only assignments to this zone will be removed.") },
                confirmButton = { Pill("Remove", t, true) {
                    if (project.removeZone(id)) {
                        deleteId = null
                        refresh()
                    }
                } }, dismissButton = { Pill("Cancel", t) { deleteId = null } })
        }
    }
    private fun refreshPanelGeometry() {
        if(panelGeometryMapping!=null) {
            panelGeometryMessage.value="Finish or cancel the active CORE preview before refreshing snapshots"
            panelGeometryRevision.intValue++
            return
        }
        if(!ble.canReadPanelPreview()) {
            panelGeometryMessage.value="Connect and authenticate to a CORE controller with Panel Preview v2"
            panelGeometryRevision.intValue++
            return
        }
        if(panelGeometryLoadInProgress)return
        panelGeometryLoadInProgress=true
        panelGeometryLoadLane=0
        panelGeometryMessage.value="Reading authoritative CORE geometry for output 1..."
        if(!ble.readPanelLaneSnapshot(0)) {
            panelGeometryLoadInProgress=false
            panelGeometryLoadLane=-1
            panelGeometryMessage.value="CORE output 1 read is busy; retry when connected"
        }
        panelGeometryRevision.intValue++
    }

    private fun updateSavedLayout(snapshot: PanelPreviewProtocol.LaneSnapshot) {
        val lane=snapshot.lane
        val saved=PanelV4DraftCodec.savedLayoutAfterRead(snapshot,outputLayouts[lane])
        if(saved==null) {
            outputLayouts.remove(lane)
            outputs.remove(lane)
            outputLoadStatus[lane]=if(snapshot.pending) "loading" else "error"
            if(outputDirty[lane]!=true) {
                layoutDraftZoneCounts.remove(lane)
                if(outputDrafts.remove(lane)!=null)
                    outputReadbackEpoch[lane]=(outputReadbackEpoch[lane]?:0)+1
            }
            return
        }
        if(saved!==snapshot)return
        runCatching { PanelV4DraftCodec.fromSnapshot(saved) }
            .onSuccess { confirmed ->
                outputLayouts[lane]=saved
                outputs[lane]=confirmed
                outputLoadStatus[lane]="ready"
                val controller=ble.authenticatedControllerIdentity()
                val key=controller to lane
                val receipt=pendingSaveReceipts[key]
                val recovered=receipt!=null&&receipt.proof.matches(controller,saved)
                if(recovered) {
                    pendingSaveReceipts.remove(key)
                    Log.i("OpenTailPanelSave","previous submitted layout verified by authoritative readback lane="+lane+" revision="+saved.activeRevision)
                    outputMessage.value="Output "+(lane+1)+" saved layout confirmed after readback."
                    if(outputDrafts[lane]==receipt?.draft) {
                        outputDirty[lane]=false
                        activateLaneState(lane)
                        clearPanelGeometryPreview("Saved layout confirmed")
                    }
                } else if(receipt!=null&&saved.activeRevision>=receipt.proof.expectedRevision) {
                    // A different confirmed image cannot prove this Save.
                    // Keep the user's draft, never resend the receipt.
                    pendingSaveReceipts.remove(key)
                }
                if(outputDirty[lane]!=true) {
                    outputDrafts[lane]=confirmed.toString()
                    outputReadbackEpoch[lane]=(outputReadbackEpoch[lane]?:0)+1
                    layoutDraftZoneCounts[lane]=confirmed.optJSONArray("zones")?.length()?:0
                }
            }
            .onFailure {
                outputLoadStatus[lane]="error"
                outputMessage.value="Couldn't read the saved layout."
            }
    }

    private fun onPanelGeometrySnapshot(snapshot: PanelPreviewProtocol.LaneSnapshot) {
        panelGeometryRevision.intValue++
        if(panelGeometryLoadInProgress) {
            if(snapshot.lane==0&&panelGeometryLoadLane==0) {
                panelGeometryLoadLane=1
                panelGeometryMessage.value="Output 1 read; reading authoritative CORE geometry for output 2..."
                if(!ble.readPanelLaneSnapshot(1)) {
                    panelGeometryLoadInProgress=false
                    panelGeometryLoadLane=-1
                    panelGeometryMessage.value="CORE output 2 read is busy; retry when connected"
                }
            } else if(snapshot.lane==1&&panelGeometryLoadLane==1) {
                panelGeometryLoadInProgress=false
                panelGeometryLoadLane=-1
                panelGeometryMessage.value="Both snapshots received; waiting for fresh status-v2 confirmation..."
            }
        }
        pumpEveryLaneGeometry()
    }

    /**
     * A saved Panel v4 draft is the one physical editor for this lane.
     * Translate its exact Save bytes to the preview map so role changes,
     * stable full IDs and ranges cannot diverge from accepted live playback.
     * Never use the other output's unsaved draft as this lane's source.
     */
    private fun withCurrentEditorDraft(
        base: GeometryTransactionManager.LayoutMapping,lane:Int
    ): GeometryTransactionManager.LayoutMapping {
        if(outputDirty[lane]!=true)return base
        val raw=outputDrafts[lane] ?: return base
        val confirmed=ble.lastConfirmedPanelSnapshot(lane)
            ?: throw IllegalStateException("A fresh Panel v4 lane snapshot is required")
        val bytes=PanelV4DraftCodec.encode(lane,JSONObject(raw),confirmed)
        return base.withLane(lane,GeometryTransactionManager.fromV4SaveCandidate(lane,bytes))
    }

    private fun startPanelGeometryPreview(lane:Int=captureOutput.intValue) {
        activateLaneState(lane)
        if(panelGeometryMapping!=null) {
            panelGeometryMessage.value="A CORE shadow preview is already active; continue editing or Commit/Cancel it"
            panelGeometryRevision.intValue++
            return
        }
        if(!ble.canReadPanelPreview()) {
            panelGeometryMessage.value="Connect and authenticate before starting a CORE preview"
            panelGeometryRevision.intValue++
            return
        }
        if(!ble.panelGeometryReady(lane)) {
            panelGeometryMessage.value="Selected output needs a fresh idle v4 status; other output playback remains active."
            ble.refreshStalePanelPrerequisite(lane,false)
            return
        }
        try {
            val left=ble.lastConfirmedPanelSnapshot(0)
            val right=ble.lastConfirmedPanelSnapshot(1)
            val baseline=if(lane==0)left else right
            if(baseline==null)throw IllegalStateException("Selected output requires a confirmed CORE snapshot")
            // The controller's verified Panel v4 maps are the baseline for
            // physical editing. An unsaved imported multi-range layout must
            // never be projected through the contiguous NativeProject model.
            val savedMapping=GeometryTransactionManager.LayoutMapping(arrayOf(
                left?.let { GeometryTransactionManager.fromV4SaveCandidate(0,it.wire) }
                    ?: GeometryTransactionManager.MappedLane(0,0,emptyList(),emptyList()),
                right?.let { GeometryTransactionManager.fromV4SaveCandidate(1,it.wire) }
                    ?: GeometryTransactionManager.MappedLane(1,0,emptyList(),emptyList())))
            val mapping=withCurrentEditorDraft(savedMapping,lane)
            val mtu=ble.panelUpdateMtu()
            val desired=mapping.lane(lane)
            val saved=savedMapping.lane(lane)
            val update=if(ble.supportsPanelResizeUpdate())
                desired.resizeBatches(saved,saved.activePixels,mtu)
            else desired.descriptorBatches(baseline,mtu)
            val batches=arrayOf(
                if(lane==0) update else emptyList(),
                if(lane==1) update else emptyList()
            )
            panelGeometryMapping=mapping
            panelGeometryActiveLane=lane
            panelGeometryAppliedMapping=null
            panelGeometryPlanTarget=mapping
            panelGeometryQueuedTarget=null
            panelGeometryBatches=batches
            panelGeometryNextBatch=intArrayOf(0,0)
            panelGeometryBeginRequested=booleanArrayOf(false,false)
            panelGeometryChanged=booleanArrayOf(
                lane==0&&mapping.lane(0).activePixels!=PanelPreviewProtocol.MapIdentity.parse(baseline).activePixels,
                lane==1&&mapping.lane(1).activePixels!=PanelPreviewProtocol.MapIdentity.parse(baseline).activePixels)
            panelGeometryActionStarted=booleanArrayOf(false,false)
            panelGeometryActionCommit=booleanArrayOf(false,false)
            panelGeometryActionDone=booleanArrayOf(false,false)
            panelGeometryBaseRevisions=intArrayOf(left?.activeRevision?:-1,right?.activeRevision?:-1)
            panelGeometryCommitRequested=false
            panelGeometryCancelRequested=false
            panelGeometryDraftValid=true
            panelGeometryEpoch.intValue++
            panelGeometryMessage.value="Opening live preview on selected output "+(panelGeometryActiveLane+1)+"..."
            panelGeometryRevision.intValue++
            pumpPanelGeometry()
        } catch(error:Exception) {
            panelGeometryMessage.value="CORE preview not started: "+(error.message?:error.javaClass.simpleName)
            panelGeometryRevision.intValue++
        }
    }

    private fun queuePanelGeometryDraftUpdate() {
        if(panelGeometryMapping==null||panelGeometryCommitRequested||panelGeometryCancelRequested)return
        try {
            val roleBase=panelGeometryQueuedTarget?:panelGeometryPlanTarget?:
                panelGeometryAppliedMapping?:panelGeometryMapping!!
            val target=withCurrentEditorDraft(roleBase,panelGeometryActiveLane)
            panelGeometryDraftValid=true
            if(panelGeometryPlanTarget!=null||panelGeometryAppliedMapping==null) {
                panelGeometryQueuedTarget=target
                panelGeometryRevision.intValue++
                return
            }
            beginNextPanelGeometryPlan(target)
            pumpPanelGeometry()
        } catch(error:Exception) {
            panelGeometryDraftValid=false
            panelGeometryQueuedTarget=null
            panelGeometryMessage.value="Draft not sent to CORE: "+(error.message?:error.javaClass.simpleName)
            panelGeometryRevision.intValue++
        }
    }

    private fun beginNextPanelGeometryPlan(targetDraft: GeometryTransactionManager.LayoutMapping) {
        val base=panelGeometryAppliedMapping?:return
        val target=withCurrentEditorDraft(targetDraft.withRolesFrom(base),panelGeometryActiveLane)
        try {
            val mtu=ble.panelUpdateMtu()
            val lane=panelGeometryActiveLane
            val desired=target.lane(lane)
            val before=base.lane(lane)
            val update=if(ble.supportsPanelResizeUpdate())
                desired.resizeBatches(before,before.activePixels,mtu)
            else {
                require(desired.activePixels==before.activePixels) {
                    "Update controller firmware to resize an active output"
                }
                desired.descriptorBatches(before,mtu)
            }
            val batches=arrayOf(
                if(lane==0) update else emptyList(),
                if(lane==1) update else emptyList()
            )
            if(batches.all { it.isEmpty() }) {
                panelGeometryAppliedMapping=target
                panelGeometryPlanTarget=null
                panelGeometryMessage.value="CORE pixel ranges are unchanged; local labels and editor metadata remain app-local"
                panelGeometryRevision.intValue++
                return
            }
            panelGeometryPlanTarget=target
            panelGeometryBatches=batches
            panelGeometryNextBatch=intArrayOf(0,0)
            panelGeometryMessage.value="Sending live Layout changes to the CORE shadow maps..."
            panelGeometryRevision.intValue++
        } catch(error:Exception) {
            panelGeometryDraftValid=false
            panelGeometryMessage.value="CORE rejected the draft transition plan: "+(error.message?:error.javaClass.simpleName)
            panelGeometryRevision.intValue++
        }
    }

    /**
     * Owner Save is a single durable Panel v4 upload. Firmware #127's live
     * candidate stays rendered while the journal promotes that SAME lane.
     * Never issue a preview COMMIT first: a partial persistent geometry
     * would violate the owner's single-action Save contract.
     */
    private fun tracePanelSave(lane:Int, step:String) {
        if(panelSaveLastStep==step)return
        panelSaveLastStep=step
        // Do not log draft contents, controller names, owner keys or pixels.
        Log.i("OpenTailPanelSave","lane="+lane+" step="+step)
    }

    private fun endQueuedSaveWithoutWrite(lane:Int, reason:String, message:String?=null) {
        // A queued request has never begun a durable transfer. Drop only the
        // request, not the editing draft or any other output's preview.
        ble.clearPanelSaveIntent(lane)
        panelSaveQueuedLane=-1
        panelSaveQueuedDraft=null
        panelSaveQueuedStartedMs=0L
        panelIdleSaveRecovery=null
        savingOutput.intValue=-1
        panelSaveDraftBase=null
        panelSaveTapMs=0L
        tracePanelSave(lane,"BLOCKED "+reason)
        outputMessage.value=message ?: ("Couldn't save Output "+(lane+1)+": "+reason+". Your edits are still here.")
    }

    private fun queuedSaveTimedOut(lane:Int, step:String):Boolean {
        val detail=if(step=="durable Save transport admission")
            step+": "+ble.panelSaveTransportBlocker() else step
        tracePanelSave(lane,detail)
        if(SystemClock.elapsedRealtime()-panelSaveQueuedStartedMs < panelSaveAckTimeoutMs)
            return false
        endQueuedSaveWithoutWrite(lane,detail+" timed out")
        return true
    }

    private fun handlePendingBegin(lane:Int, stage:String) {
        val blocker=ble.panelBeginBlocker(lane,panelGeometryMapping)
        val readLane=if(ble.panelIdleSaveBlocker(lane)!=null) lane else blocker.idleMismatchLane
        if(readLane<0) {
            queuedSaveTimedOut(lane,stage+": "+blocker.detail)
        } else if(panelBeginRereadLane>=0) {
            endQueuedSaveWithoutWrite(lane,blocker.detail,layoutReadError(readLane))
        } else {
            panelBeginRereadLane=readLane
            panelIdleSaveRecovery=GeometryTransactionManager.IdleSaveRecovery(
                SystemClock.elapsedRealtime(),blocker.detail)
            tracePanelSave(lane,blocker.detail+"; refreshing output layout")
        }
    }

    private fun layoutReadError(lane:Int) =
        "Couldn't confirm Output "+(lane+1)+"'s layout. Your edits are still here."

    /**
     * Exactly one owner-selected v4 draft is frozen here. A live BEGIN or
     * UPDATE ATT write is not controller acceptance. The manager transitions
     * to ACTIVE only after status-v2 acknowledges the matching session and
     * sequence; a durable Save begins only after the full physical candidate
     * matches that acknowledged image. Never retry an uncertain durable write.
     */
    private fun pumpPanelQueuedSave() {
        val lane=panelSaveQueuedLane
        if(lane !in 0..1)return
        val requested=panelSaveQueuedDraft
        if(requested==null||savingOutput.intValue!=lane||!ble.canConfigure()) {
            endQueuedSaveWithoutWrite(lane,"controller disconnected or queued request unavailable")
            return
        }
        activateLaneState(lane)
        val manager=ble.panelGeometryManager(lane)
        if(panelGeometryCommitRequested || panelGeometryCancelRequested ||
            !panelGeometryDraftValid) {
            endQueuedSaveWithoutWrite(lane,"selected output edit or transaction is not valid")
            return
        }
        // A failed live attempt may recover only through authoritative
        // reconciliation. A queued Save has never submitted durable bytes.
        if(panelIdleSaveRecovery==null &&
            (manager?.syncUncertain()==true ||
             manager?.state()==GeometryTransactionManager.State.RECONCILING)) {
            if(panelBeginRereadLane>=0) {
                endQueuedSaveWithoutWrite(lane,"selected output remains uncertain after reread: "+manager?.lastError(),layoutReadError(lane))
                return
            }
            panelBeginRereadLane=lane
            panelIdleSaveRecovery=GeometryTransactionManager.IdleSaveRecovery(
                SystemClock.elapsedRealtime(),ble.panelIdleSaveBlocker(lane)?:"selected output reconciliation")
            return
        }
        if(panelIdleSaveRecovery==null&&panelGeometryBeginRequested[lane]&&
            manager?.state()==GeometryTransactionManager.State.READY&&ble.panelIdleSaveBlocker(lane)==null) {
            // A previously accepted lease has been retired by CORE. Discard
            // only the obsolete local plan, not the user's unsaved draft.
            clearPanelGeometryPreview("Preparing layout…")
        }
        // The frozen Save owns one read-only repair of its selected output.
        val recovery=panelIdleSaveRecovery
        if(recovery!=null) {
            val readLane=if(panelBeginRereadLane>=0) panelBeginRereadLane else lane
            val blocker=ble.panelIdleSaveBlocker(readLane)
            val rereadPending=ble.idleSaveRereadPending(readLane)
            when(recovery.evaluate(SystemClock.elapsedRealtime(),blocker,rereadPending)) {
                GeometryTransactionManager.IdleSaveRecovery.Action.REQUEST_REREAD -> {
                    if(ble.requestIdleSaveReread(readLane)) {
                        recovery.markRereadQueued()
                        tracePanelSave(lane,"serialized reread queued for Output "+(readLane+1))
                    } else {
                        tracePanelSave(lane,"reread admission: "+ble.panelSaveTransportBlocker())
                    }
                    return
                }
                GeometryTransactionManager.IdleSaveRecovery.Action.WAIT -> return
                GeometryTransactionManager.IdleSaveRecovery.Action.BLOCK -> {
                    // Do not report a previous Save's read error if this
                    // request never acquired the read slot. Preserve the
                    // original mismatch when the replacement pair is incomplete.
                    val detail=if(!recovery.rereadQueued()||rereadPending)
                        recovery.failure(null)+"; bounded reread "+
                            (if(rereadPending)"incomplete" else "not admitted")+
                            ": "+ble.panelSaveTransportBlocker()
                        else ble.idleSaveRereadError() ?: recovery.failure(blocker)
                    endQueuedSaveWithoutWrite(lane,"layout reread blocked: "+detail,layoutReadError(readLane))
                    return
                }
                GeometryTransactionManager.IdleSaveRecovery.Action.READY -> {
                    val error=ble.idleSaveRereadError()
                    if(error!=null) {
                        endQueuedSaveWithoutWrite(lane,"layout reread failed: "+error,layoutReadError(readLane))
                        return
                    }
                    tracePanelSave(lane,"layout reread agrees; checking frozen draft")
                    if(panelBeginRereadLane>=0) {
                        panelIdleSaveRecovery=null
                        // No BEGIN has been sent. Rebuild the plan against the new map.
                        clearPanelGeometryPreview("Preparing layout…")
                    }
                }
            }
        }
        val snapshot=ble.lastConfirmedPanelSnapshot(lane)
        if(snapshot==null) {
            ble.refreshStalePanelPrerequisite(lane,false)
            queuedSaveTimedOut(lane,"O"+(lane+1)+" authoritative snapshot stale")
            return
        }
        val expected=panelSaveDraftBase
        if(!snapshot.sameSavedLayout(expected)) {
            endQueuedSaveWithoutWrite(lane,"saved layout changed since tap",
                "The controller layout changed. Your edits are still here. Review them before saving.")
            return
        }
        val upload=runCatching {
            GeometryTransactionManager.fromV4SaveCandidate(
                lane,PanelV4DraftCodec.encode(lane,JSONObject(requested),snapshot))
        }.getOrElse {
            endQueuedSaveWithoutWrite(lane,"candidate validation: "+(it.message?:"invalid draft"))
            return
        }
        val persisted=GeometryTransactionManager.fromV4SaveCandidate(lane,snapshot.wire)
        val unbegun=panelGeometryMapping==null||!panelGeometryBeginRequested[lane]
        val idleMatches=unbegun&&GeometryTransactionManager.sameLiveGeometry(persisted,upload)
        if(recovery!=null&&panelBeginRereadLane<0&&!idleMatches) {
            endQueuedSaveWithoutWrite(lane,"metadata-only Save: authoritative physical geometry changed during reread; review draft")
            return
        }
        val accepted=if(idleMatches) {
            // Metadata-only: no shadow session is necessary. A fresh same-lane
            // idle status must prove that the persisted geometry is rendered.
            val blocker=ble.panelIdleSaveBlocker(lane)
            if(blocker!=null) {
                if(panelBeginRereadLane>=0) {
                    endQueuedSaveWithoutWrite(lane,blocker,layoutReadError(lane))
                    return
                }
                tracePanelSave(lane,"metadata-only Save: "+blocker)
                panelIdleSaveRecovery=GeometryTransactionManager.IdleSaveRecovery(
                    SystemClock.elapsedRealtime(),blocker)
                return
            }
            tracePanelSave(lane,"persisted physical geometry matches; BEGIN unnecessary")
            true
        } else {
            if(panelGeometryMapping==null) {
                if(outputDrafts[lane]!=requested) {
                    endQueuedSaveWithoutWrite(lane,"draft changed before live BEGIN; Save again")
                    return
                }
                startPanelGeometryPreview(lane)
                if(!panelGeometryBeginRequested[lane])handlePendingBegin(lane,"BEGIN preparation")
                return
            }
            if(!panelGeometryBeginRequested[lane]) {
                // Drive admission from the Save owner, not Layout's page effect.
                pumpPanelGeometry()
                if(!panelGeometryBeginRequested[lane]) {
                    handlePendingBegin(lane,"BEGIN not queued")
                    return
                }
            }
            val stage=when {
                manager?.state()==GeometryTransactionManager.State.BEGINNING -> "BEGIN acknowledgement"
                manager?.state()==GeometryTransactionManager.State.UPDATE_PENDING -> "UPDATE acknowledgement"
                panelGeometryPlanTarget!=null||panelGeometryQueuedTarget!=null -> "live UPDATE sequence"
                manager?.state()!=GeometryTransactionManager.State.ACTIVE -> "live status acknowledgement"
                else -> ""
            }
            if(stage.isNotEmpty()) {
                queuedSaveTimedOut(lane,stage)
                return
            }
            val acknowledged=panelGeometryAppliedMapping?.lane(lane)
            GeometryTransactionManager.sameLiveGeometry(acknowledged,upload)
        }
        if(!accepted) {
            if(panelGeometryPlanTarget==null && panelGeometryQueuedTarget==null &&
                ble.panelGeometryManager(lane)?.state()==GeometryTransactionManager.State.ACTIVE &&
                outputDrafts[lane]==requested) {
                tracePanelSave(lane,"planning missing live geometry UPDATE")
                queuePanelGeometryDraftUpdate()
            }
            queuedSaveTimedOut(lane,"requested live geometry not yet accepted")
            return
        }
        val controller=ble.authenticatedControllerIdentity()
        val receipt=runCatching {
            PanelV4DraftCodec.SaveReceipt(controller,lane,snapshot,
                PanelV4DraftCodec.encode(lane,JSONObject(requested),snapshot))
        }.getOrElse {
            endQueuedSaveWithoutWrite(lane,"cannot establish durable Save readback evidence")
            return
        }
        if(!ble.savePanelV4(lane,requested,expected)) {
            queuedSaveTimedOut(lane,"durable Save transport admission")
            return
        }
        tracePanelSave(lane,"durable Save submitted once; awaiting authoritative readback")
        panelSaveSubmittedDrafts[lane]=requested
        pendingSaveReceipts[controller to lane]=PendingSaveReceipt(receipt,requested)
        panelSaveDraftBase=null
        panelSaveQueuedLane=-1
        panelSaveQueuedDraft=null
        panelSaveQueuedStartedMs=0L
        panelIdleSaveRecovery=null
        outputMessage.value="Saving…"
    }

    private fun pumpPanelGeometry() {
        val mapping=panelGeometryMapping?:return
        if(panelSaveQueuedLane==panelGeometryActiveLane&&panelIdleSaveRecovery!=null&&
            !panelGeometryBeginRequested[panelGeometryActiveLane])return
        if(panelGeometryCommitRequested||panelGeometryCancelRequested) {
            pumpPanelGeometryActions()
            return
        }
        val lane=panelGeometryActiveLane
        if(lane !in 0..1)return
        if(!panelGeometryBeginRequested[lane]) {
            if(ble.beginPanelPreview(lane,mapping)) {
                panelGeometryBeginRequested[lane]=true
                panelGeometryMessage.value="Output "+(lane+1)+" live mapping requested; checking controller status..."
                panelGeometryRevision.intValue++
            } else {
                // Do not abandon the prepared mapping on a stale status.
                // The transport serializes a fresh lane snapshot/status pair.
                ble.refreshStalePanelPrerequisite(lane,false)
            }
            return
        }
        val manager=ble.panelGeometryManager(lane)?:return
        if(manager.state()==GeometryTransactionManager.State.READY&&
            ble.panelIdleSaveBlocker(lane)==null) {
            // The firmware has authoritatively retired this preview. A future
            // edit/Save can build a new plan from the saved image.
            clearPanelGeometryPreview("Live session ended; unsaved edits retained.")
            return
        }
        if(manager.syncUncertain()) {
            panelGeometryMessage.value="Output "+(lane+1)+" synchronization uncertain; no further live writes"
            panelGeometryRevision.intValue++
            return
        }
        if(manager.state()!=GeometryTransactionManager.State.ACTIVE)return
        val plan=panelGeometryPlanTarget
        if(plan!=null) {
            if(panelGeometryNextBatch[lane]<panelGeometryBatches[lane].size) {
                val batch=panelGeometryBatches[lane][panelGeometryNextBatch[lane]]
                if(ble.updatePanelPreview(lane,plan.lane(lane).candidateWire(),batch)) {
                    panelGeometryNextBatch[lane]++
                    panelGeometryChanged[lane]=true
                    panelGeometryMessage.value="Output "+(lane+1)+" live UPDATE sent; awaiting controller acceptance..."
                    panelGeometryRevision.intValue++
                }
                return
            }
            if(manager.state()!=GeometryTransactionManager.State.ACTIVE)return
            panelGeometryAppliedMapping=plan
            panelGeometryPlanTarget=null
            val queued=panelGeometryQueuedTarget
            if(queued!=null) {
                panelGeometryQueuedTarget=null
                beginNextPanelGeometryPlan(queued)
                return
            }
            panelGeometryMessage.value="Live mapping active on output "+(lane+1)+"; no Save required for playback."
            panelGeometryRevision.intValue++
        } else {
            val queued=panelGeometryQueuedTarget
            if(queued!=null) {
                panelGeometryQueuedTarget=null
                beginNextPanelGeometryPlan(queued)
            }
        }
    }

    private fun commitPanelGeometryPreview() {
        if(panelGeometryMapping==null) {
            panelGeometryMessage.value="Start a CORE preview before committing"
            panelGeometryRevision.intValue++
            return
        }
        if(panelGeometryPlanTarget!=null||panelGeometryQueuedTarget!=null||!panelGeometryDraftValid) {
            panelGeometryMessage.value="Wait for all draft updates to be acknowledged before Commit"
            panelGeometryRevision.intValue++
            return
        }
        if(panelGeometryActiveLane !in 0..1 ||
            ble.panelGeometryManager(panelGeometryActiveLane)?.state()!=GeometryTransactionManager.State.ACTIVE) {
            panelGeometryMessage.value="Selected output live transaction is not yet active"
            panelGeometryRevision.intValue++
            return
        }
        panelGeometryCommitRequested=true
        panelGeometryCancelRequested=false
        panelGeometryActionStarted=booleanArrayOf(false,false)
        panelGeometryActionCommit=booleanArrayOf(false,false)
        panelGeometryActionDone=booleanArrayOf(false,false)
        panelGeometryMessage.value="Commit requested; CORE must confirm COMMITTED and return fresh authoritative snapshots before success is shown..."
        panelGeometryRevision.intValue++
        pumpPanelGeometry()
    }

    private fun cancelPanelGeometryPreview() {
        if(panelGeometryMapping==null)return
        if(panelGeometryCommitRequested) {
            panelGeometryMessage.value="CORE commit is already in progress; waiting for authoritative reconciliation"
            panelGeometryRevision.intValue++
            return
        }
        panelGeometryCancelRequested=true
        panelGeometryActionStarted=booleanArrayOf(false,false)
        panelGeometryActionCommit=booleanArrayOf(false,false)
        panelGeometryActionDone=booleanArrayOf(false,false)
        panelGeometryMessage.value="Cancel requested; waiting for CORE to discard both shadow maps..."
        panelGeometryRevision.intValue++
        pumpPanelGeometry()
    }

    private fun pumpPanelGeometryActions() {
        for(lane in 0..1) {
            if(!panelGeometryBeginRequested[lane]) {
                panelGeometryActionDone[lane]=true
                continue
            }
            val manager=ble.panelGeometryManager(lane)?:return
            if(panelGeometryActionStarted[lane]) {
                val confirmedRevision=manager.lastConfirmed()?.revision?:-1
                val expectedCommit=panelGeometryActionCommit[lane]
                val revisionMatches=if(expectedCommit)confirmedRevision!=panelGeometryBaseRevisions[lane]
                    else confirmedRevision==panelGeometryBaseRevisions[lane]
                val reconciled=manager.state()==GeometryTransactionManager.State.READY&&revisionMatches
                if(reconciled) {
                    panelGeometryActionDone[lane]=true
                    continue
                }
                if(manager.state()==GeometryTransactionManager.State.READY) {
                    panelGeometryMessage.value="CORE output "+(lane+1)+" did not confirm the expected geometry revision; no success reported"
                    panelGeometryRevision.intValue++
                    return
                }
                return
            }
            if(manager.state()==GeometryTransactionManager.State.READY) {
                if(panelGeometryCommitRequested&&panelGeometryChanged[lane]) {
                    panelGeometryMessage.value="CORE output "+(lane+1)+" preview ended before its required commit"
                    panelGeometryRevision.intValue++
                    return
                }
                panelGeometryActionDone[lane]=true
                continue
            }
            if(manager.state()!=GeometryTransactionManager.State.ACTIVE)return
            val shouldCommit=panelGeometryCommitRequested&&panelGeometryChanged[lane]
            val sent=if(shouldCommit)ble.commitPanelPreview(lane) else ble.cancelPanelPreview(lane)
            if(sent) {
                panelGeometryActionStarted[lane]=true
                panelGeometryActionCommit[lane]=shouldCommit
                panelGeometryMessage.value=(if(shouldCommit)"Committing" else "Cancelling")+
                    " CORE output "+(lane+1)+"; waiting for authoritative readback..."
                panelGeometryRevision.intValue++
            }
            return
        }
        if(panelGeometryActionDone.all { it }) {
            val result=if(!panelGeometryCommitRequested)
                "Preview cancelled only by explicit owner action"
            else "Preview transaction verified by authoritative readback"
            clearPanelGeometryPreview(result)
        }
    }

    private fun clearPanelGeometryPreview(message:String) {
        val lane=panelGeometryActiveLane
        panelGeometryMapping=null
        panelGeometryAppliedMapping=null
        panelGeometryPlanTarget=null
        panelGeometryQueuedTarget=null
        panelGeometryBatches=arrayOf(emptyList<Array<PanelPreviewProtocol.UpdateDescriptor>>(),emptyList<Array<PanelPreviewProtocol.UpdateDescriptor>>())
        panelGeometryNextBatch=intArrayOf(0,0)
        panelGeometryBeginRequested=booleanArrayOf(false,false)
        panelGeometryChanged=booleanArrayOf(false,false)
        panelGeometryActionStarted=booleanArrayOf(false,false)
        panelGeometryActionCommit=booleanArrayOf(false,false)
        panelGeometryActionDone=booleanArrayOf(false,false)
        panelGeometryBaseRevisions=intArrayOf(-1,-1)
        panelGeometryCommitRequested=false
        panelGeometryCancelRequested=false
        panelGeometryDraftValid=true
        if(lane in 0..1)lanePreviewStates[lane]=LanePreviewState()
        panelGeometryEpoch.intValue++
        panelGeometryMessage.value=message
        panelGeometryRevision.intValue++
    }

    private fun addZoneAfter(index: Int): String? {
        val position = index + 1
        if (!project.addZoneAt("Zone " + (project.zoneCount() + 1), 0, position))
            return null
        val id=project.zone(position)?.optString("id")?.takeIf { it.isNotEmpty() }
        refresh()
        return id
    }
    @Composable
    private fun TriggersPage(t: Tone) {
        val modelRevision = revision.intValue
        // Snapshots refresh after each committed edit, including while the
        // existing multi-select editor stays open.
        val profiles = remember(modelRevision) { JSONObject(project.profiles().toString()) }
        var selections by remember { mutableStateOf(setOf<String>()) }
        var editing by remember { mutableStateOf(false) }
        var adding by remember { mutableStateOf(false) }
        var newTrigger by remember { mutableStateOf("") }
        var triggerMessage by remember { mutableStateOf("") }
        var triggerToDelete by remember { mutableStateOf<String?>(null) }
        val names = profiles.names()
        val keys = (0 until (names?.length() ?: 0))
            .mapNotNull { names?.optString(it) }
            .filterNot { it == "Startup" || it == "Shutdown" || it == "Show" }
            .sortedWith(compareBy({ name ->
                val order = listOf("Park", "Brake", "Left Turn", "Right Turn", "Hazards", "Reverse")
                val index = order.indexOf(name)
                if (index >= 0) index else 100
            }, { it }))
        Title("Triggers",t)
        EffectsPreview(t,selectedEffect.intValue)
        if(triggerMessage.isNotEmpty()) Caption(triggerMessage,t)
        Panel(t) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Triggers",Modifier.weight(1f),color=t.fg,fontSize=16.sp,fontWeight=FontWeight.Bold)
            Pill("+ Add",t) { adding=true }
        }
        keys.forEach { name ->
            val profile = profiles.optJSONObject(name) ?: project.trigger(name)
            val selected = name in selections
            val assigned = profile.optJSONArray("zones")?.length() ?: 0
            Row(Modifier.fillMaxWidth().heightIn(min=44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(if(selected) t.raised else t.surface)
                .clickable { selections=if(selected) selections-name else selections+name },
                verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(16.dp)) {
                    drawCircle(if(selected) t.fg else t.muted)
                    if (selected) {
                        // Check remains inside the original 16dp circle.
                        val unit = size.minDimension / 16f
                        drawLine(t.bg, Offset(4f*unit, 8f*unit),
                            Offset(7f*unit, 11f*unit), strokeWidth = 2f*unit)
                        drawLine(t.bg, Offset(7f*unit, 11f*unit),
                            Offset(12.5f*unit, 5.5f*unit), strokeWidth = 2f*unit)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(name,color=t.fg,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                    Caption(profile.optString("pattern", "Solid") +
                        if(assigned > 0) " · $assigned zones" else "", t)
                }
                // Only user-created triggers may be deleted.
                if (profile.optString("kind") == "trigger-custom")
                    IconAction("Delete " + name, "delete", t) { triggerToDelete = name }
            }
        }
        Pill("Edit Selected", t, selections.isNotEmpty(), enabled=selections.isNotEmpty()) {
            if(selections.isNotEmpty()) editing = true
        }
        }
        if(adding) AlertDialog(containerColor=t.surface, 
            onDismissRequest={ adding=false },
            title={ Text("Add trigger") },
            text={ Field(newTrigger,"Custom trigger name",t){ newTrigger=it.take(32) } },
            confirmButton={ Pill("Add",t,true) {
                if(project.customTrigger(newTrigger)){
                    selections=setOf(newTrigger)
                    newTrigger=""
                    adding=false
                    refresh()
                }else triggerMessage="Could not add trigger"
            } },
            dismissButton={ Pill("Cancel",t){ adding=false } })
        if (triggerToDelete != null) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { triggerToDelete = null },
            title = { Text("Delete custom trigger?") },
            text = { Text("Remove " + triggerToDelete + " from this project?") },
            confirmButton = { Pill("Delete", t, true) {
                val target = triggerToDelete
                if(target != null && project.deleteTrigger(target)) {
                    selections = selections - target
                    editing = false
                    triggerToDelete = null
                    refresh()
                } else triggerMessage = "Could not delete custom trigger"
            } },
            dismissButton = { Pill("Cancel", t) { triggerToDelete = null } })
        if (editing) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { editing = false },
            title = { Text("Assign zones to " + selections.size + " triggers") },
            text = {
                Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    val first=selections.firstOrNull()?.let { profiles.optJSONObject(it) }
                    val initialFx=NativeEffectCatalog.byName(first?.optString("pattern","Solid") ?: "Solid")
                    val initialColor=first?.optString("color","#ffffff") ?: "#ffffff"
                    fun roleHex(role: Int): String = when(role){
                        0->first?.optString("color","#ffffff") ?: "#ffffff"
                        1->first?.optString("secondary","#000000") ?: "#000000"
                        else->first?.optString("accent","#ffffff") ?: "#ffffff"
                    }
                    fun roleArgb(role:Int):Int =
                        runCatching { android.graphics.Color.parseColor(roleHex(role)) }
                            .getOrDefault(0xffffffff.toInt())
                    ApprovedWledEffectsEditor(
                        selectedId = initialFx.id,
                        effectOptions = NativeEffectCatalog.generalEffects(),
                        scopeKey = "triggers:" + selections.sorted().joinToString("|"),
                        prefs = prefs,
                        paletteFor = { id ->
                            NativePaletteEngine.lookup(project.raw(),id,roleArgb(0),
                                roleArgb(1),null,roleArgb(2))
                        },
                        readSetting = { field, fallback ->
                            if(field=="brightness")
                                (first?.optInt("brightness",85) ?: 85)*255/100
                            else first?.optInt(field,fallback) ?: fallback
                        },
                        readColor = { role -> roleArgb(role) },
                        readPalette = { first?.optInt("paletteId",0) ?: 0 },
                        onSelected = { selected ->
                            // An unselected physical trigger stays assigned a safe
                            // local Solid design, never a disabled vehicle signal.
                            val fx=NativeEffectCatalog.byId(selected ?: 0).name
                            if(project.editTriggerStyle(selections,fx,null)) refresh()
                            else triggerMessage="Could not save trigger effect"
                        },
                        onParam = { _,field,value ->
                            val fieldValue=if(field=="brightness")value*100/255 else value
                            val saved=if(field in setOf("brightness","speed","intensity"))
                                project.editTriggerParameter(selections,field,fieldValue)
                            else project.editTriggerEditorField(selections,field,fieldValue)
                            if(saved) refresh()
                            else triggerMessage="Could not save trigger parameter"
                        },
                        onColor = { _,slot,rgb ->
                            val hex=String.format("#%06X",rgb and 0xffffff)
                            val saved=if(slot==0) project.editTriggerStyle(selections,null,hex)
                                else project.editTriggerEditorField(selections,
                                    if(slot==1)"secondary" else "accent",hex)
                            if(saved) refresh()
                            else triggerMessage="Could not save trigger color"
                        },
                        onPalette = { _,id ->
                            if(project.editTriggerEditorField(selections,"paletteId",id)) refresh()
                            else triggerMessage="Could not save trigger palette"
                        }
                    )
                    if(project.zoneCount()==0) Caption("Add zones in Layout first.",t)
                    for(i in 0 until project.zoneCount()) {
                        val zone=project.zone(i) ?: continue
                        val zoneId=zone.optString("id")
                        val checked=selections.all { name ->
                            val assigned=profiles.optJSONObject(name)?.optJSONArray("zones")
                            (0 until (assigned?.length() ?: 0))
                                .any { assigned?.optString(it)==zoneId }
                        }
                        Pill(zone.optString("name") + (if(checked) " ✓" else ""),t,checked) {
                            if(project.assignMany(selections,zoneId,!checked)) refresh()
                            else triggerMessage="Could not save zone assignments"
                        }
                    }
                }
            },
            confirmButton = { Pill("Done",t,true) { editing=false } })
    }
    @Composable
    private fun CoreTriggerMappingPage(t: Tone) {
        // BLE connection state is not Compose state. Observe the existing
        // status signal so the optional panel appears/disappears immediately.
        val canMap = remember(bleMessage.value) { ble.canMapTriggers() }
        if (!canMap) return // Older firmware keeps offline authoring intact
        val snapshot = coreTriggerMapping.value
        val names = listOf("Disabled", "Park", "Brake", "Left", "Right",
            "Reverse", "AUX1", "AUX2", "AUX3")
        var draft by remember(snapshot) { mutableStateOf(snapshot?.functions?.toList() ?: emptyList()) }
        var confirm by remember { mutableStateOf(false) }
        Panel(t) {
            Caption("CORE input mapping · authorized BLE v1 · IN1–IN8 are logical functions, not GPIO selections", t)
            Pill("Read CORE input mapping", t) { ble.readTriggerMap() }
            if (snapshot != null) {
                Caption("Revision " + snapshot.revision +
                    " · physical mask " + snapshot.rawPhysicalMask +
                    " · effective mask " + snapshot.effectiveMask +
                    (if (!snapshot.persisted) " · pending application or unsaved"
                     else if (snapshot.status != 0) " · active map read; last save rejected (" + snapshot.status + ")"
                     else " · active/persisted"), t)
                for (i in 0 until NativeTriggerMappingCodec.INPUTS) {
                    Caption("IN" + (i + 1) + " → " + names[draft[i]], t)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEachIndexed { id, name ->
                            Pill(name, t, draft[i] == id) {
                                draft = draft.toMutableList().also { it[i] = id }
                            }
                        }
                    }
                }
                if (snapshot.persisted && snapshot.revision in 1..65534)
                    Pill("Save mapping to CORE · verify readback", t, true) { confirm = true }
                else Caption("CORE mapping cannot be edited until the pending profile applies, a valid readback is loaded, or revisions are available.", t)
            } else Caption("Read the authenticated CORE map before editing; no writes on selection.", t)
        }
        if (confirm && snapshot != null && snapshot.persisted &&
            snapshot.revision in 1..65534) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { confirm = false },
            title = { Text("Save physical input mapping?") },
            text = { Text("CORE will reject active triggers or stale revisions. Readback must confirm the saved mapping. Offline trigger styles are separate.") },
            confirmButton = { Pill("Save mapping", t, true) {
                ble.saveTriggerMap(snapshot.revision, draft.toIntArray())
                confirm = false
            } },
            dismissButton = { Pill("Cancel", t) { confirm = false } })
    }
    @Composable
    private fun AutoEventsPage(t: Tone, previewEffect: (Int) -> Unit) {
        val modelRevision = revision.intValue
        val eventProfiles = remember(modelRevision) {
            listOf("Startup", "Shutdown").associateWith { JSONObject(project.trigger(it).toString()) }
        }
        Title("Auto Events", t)
        var selectedEvent by remember { mutableStateOf("Startup") }
        // The event's own saved animation drives this preview; it is not the
        // last-used Show Modes effect. A Preview tap stays on Auto Events.
        val eventPreviewId=autoEventPreviewEffect.intValue.takeIf { it >= 0 }
            ?: NativeEffectCatalog.byName(eventProfiles.getValue(selectedEvent)
                .optString("eventFx","Solid")).id
        val eventPreview=eventProfiles.getValue(selectedEvent)
        EffectsPreview(t, eventPreviewId, animateOffline=true, settingsOverride=intArrayOf(
            android.graphics.Color.parseColor(eventPreview.optString("color","#ffffff")),
            android.graphics.Color.parseColor(eventPreview.optString("secondary","#000000")),
            eventPreview.optInt("speed",128),eventPreview.optInt("intensity",128),
            eventPreview.optInt("brightness",100)*255/100,eventPreview.optInt("paletteId",0),
            if(eventPreview.has("accent"))
                android.graphics.Color.parseColor(eventPreview.optString("accent","#000000"))
            else Int.MIN_VALUE))
        var eventEditing by remember { mutableStateOf<String?>(null) }
        var choosing by remember { mutableStateOf<String?>(null) }
        var search by remember { mutableStateOf("") }
        var eventMessage by remember { mutableStateOf("") }
        if (eventMessage.isNotEmpty()) Caption(eventMessage, t)
        fun applyAutoEvent(event: String, field: String, value: Any): Boolean {
            val saved = project.setAutoEvent(event, field, value)
            eventMessage = if (saved) "" else "Could not save " + event + " settings"
            if (saved) refresh()
            // One-shot events replay their own source frames from t=0
            // after a locally saved edit, never restart a physical Show.
            if (saved && (offlinePreview.value || !ble.canControl()) && selectedEvent == event)
                offlineReplay.intValue++
            return saved
        }
        listOf("Startup", "Shutdown").forEach { key ->
            val event = eventProfiles.getValue(key)
            Panel(t,minHeight=70.dp,fill=if(selectedEvent==key) (if(t.bg==Color.Black) Color(0xFF272727) else t.raised) else t.surface) {
                val enabled = event.optBoolean("eventUiEnabled", false)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable {
                        if(selectedEvent!=key) {
                            autoEventPreviewEffect.intValue=-1
                            if (offlinePreview.value || !ble.canControl()) offlineReplay.intValue++
                        }
                        selectedEvent=key
                        eventEditing=if(eventEditing==key) null else key
                    }) {
                        Text(key, color = t.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Caption(event.optString("eventFx", "Solid"), t)
                    }
                    Pill(if (enabled) "On" else "Off", t, enabled) {
                        applyAutoEvent(key, "eventUiEnabled", !enabled)
                    }
                }
                if (eventEditing == key) {
                // Dedicated Startup/Shutdown authoring reuses the exact
                // approved WLED+ interface. Local event fields never write
                // Show Modes settings, BLE, or trigger safety mappings.
                val eventEffect=NativeEffectCatalog.byName(event.optString("eventFx","Solid"))
                fun eventColor(slot:Int):Int =
                    runCatching { android.graphics.Color.parseColor(
                        event.optString(when(slot){0->"color";1->"secondary";else->"accent"},
                            if(slot==0)"#ffffff" else "#000000")) }
                        .getOrDefault(0xffffffff.toInt())
                ApprovedWledEffectsEditor(
                    selectedId=eventEffect.id,
                    effectOptions=NativeEffectCatalog.autoEventChoices(key),
                    scopeKey="auto-event:"+key,
                    prefs=prefs,
                    paletteFor={ id -> NativePaletteEngine.lookup(project.raw(),id,
                        eventColor(0),eventColor(1),null,eventColor(2)) },
                    readSetting={ field,fallback ->
                        if(field=="brightness")event.optInt("brightness",100)*255/100
                        else event.optInt(field,fallback)
                    },
                    readColor={ slot -> eventColor(slot) },
                    readPalette={ event.optInt("paletteId",0) },
                    onSelected={ id ->
                        val fx=NativeEffectCatalog.byId(id ?: 0)
                        if(NativeEffectCatalog.isAllowedForAutoEvent(key,fx.id) &&
                           applyAutoEvent(key,"eventFx",fx.name))
                            autoEventPreviewEffect.intValue=-1
                    },
                    onParam={ _,field,value ->
                        applyAutoEvent(key,field,
                            if(field=="brightness")value*100/255 else value)
                    },
                    onColor={ _,slot,rgb ->
                        applyAutoEvent(key,when(slot){0->"color";1->"secondary";else->"accent"},
                            String.format("#%06X",rgb and 0xffffff))
                    },
                    onPalette={ _,id -> applyAutoEvent(key,"paletteId",id) }
                )
                val fade = event.optInt("eventUiFadeMs", 0).coerceIn(0, 5000)
                ValueSlider("Transition fade (ms)", fade, 5000, t) {
                    applyAutoEvent(key, "eventUiFadeMs", it)
                }
                val tenths = (event.optDouble("eventDuration", 2.0) * 10.0).toInt().coerceIn(2, 300)
                ValueSlider("Duration (tenths of sec)", tenths, 300, t) {
                    applyAutoEvent(key, "eventDuration", it.coerceAtLeast(2) / 10.0)
                }
                Pill("Preview offline", t) {
                    val selected = NativeEffectCatalog.byName(event.optString("eventFx", "Solid"))
                    previewEffect(selected.id)
                }
                Caption("Offline preview inspects exact design pixels; CORE provides animation.", t)
                }
            }
        }
        choosing?.let { key ->
            AlertDialog(containerColor=t.surface, onDismissRequest = { choosing = null },
                title = { Text("Select " + key + " animation") },
                text = {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Field(search, "Search effects", t) { search = it }
                        // Show all matching choices; the old 15-item
                        // alphabetic cap hid Materialize, Random Materialize,
                        // Smooth Fade and Strobe (owner Test 86).
                        NativeEffectCatalog.autoEventChoices(key)
                            .filter { it.name.contains(search, ignoreCase = true) }
                            .forEach { item ->
                                Pill(item.name, t) {
                                    if (applyAutoEvent(key, "eventFx", item.name)) {
                                        autoEventPreviewEffect.intValue=-1
                                        choosing = null
                                    }
                                }
                            }
                    }
                },
                confirmButton = { Pill("Done", t, true) { choosing = null } })
        }
    }
    @Composable
    private fun CorePaletteTransferPanel(t: Tone) {
        var slotText by rememberSaveable { mutableStateOf("0") }
        var stopsText by rememberSaveable {
            mutableStateOf("0:#FF0000,255:#0000FF")
        }
        var deleteConfirm by remember { mutableStateOf(false) }
        val slot = slotText.toIntOrNull()
        val validSlot = slot != null && slot in 0..127
        val matchesReadback = validSlot &&
            paletteLoadedSlot.intValue == slot && paletteLoadedRevision.longValue >= 0L
        Panel(t) {
            Title("CORE custom palettes", t)
            Caption("Authenticated BLE v3 · 128 slots · 2–18 exact RGB stops. " +
                "Stored in CORE flash only after explicit Upload/Delete and verified readback.", t)
            Pill("Check CORE palette v3", t) {
                if (!ble.negotiatePaletteV3())
                    paletteTransferMessage.value = "Authorize a CORE advertising palette v3 and finish the current BLE transfer"
            }
            Caption(if (paletteV3Supported.value)
                "CORE v3 capability negotiated · palette IDs 200 down to 73"
                else "No authenticated v3 palette capability verified; older CORE stays offline-only", t)
            Field(slotText, "Palette slot 0–127", t) {
                slotText = it.filter { c -> c.isDigit() }.take(3)
            }
            if (validSlot) Caption("Custom palette ID " + (200 - slot!!), t)
            Field(stopsText, "0:#FF0000,128:#00FF00,255:#0000FF", t) {
                stopsText = it.take(320)
            }
            Caption("Strictly increasing positions; include 0 and 255. " +
                "Example: 0:#FF0000,255:#0000FF", t)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Download / query", t) {
                    if (!validSlot || !ble.downloadPalette(slot!!))
                        paletteTransferMessage.value = "Negotiate v3, authorize, and enter a valid slot"
                }
                Pill("Upload / verify", t) {
                    if (!matchesReadback) {
                        paletteTransferMessage.value = "Download this slot first to obtain its current revision"
                    } else if (ble.uploadPalette(slot!!, paletteLoadedRevision.longValue, stopsText)) {
                        paletteLoadedSlot.intValue = -1 // no save success until CRC/readback confirms
                        paletteTransferMessage.value = "Upload requested · verifying CORE NVS and RGB stops"
                        invalidateCoreFrame()
                    } else paletteTransferMessage.value = "Upload rejected; check BLE state or exact stop syntax"
                }
                Pill("Delete", t) {
                    if (matchesReadback && paletteLoadedPresent.value) deleteConfirm = true
                    else paletteTransferMessage.value = "Download a present palette before deleting"
                }
            }
            if (matchesReadback) {
                Caption("CORE revision " + paletteLoadedRevision.longValue +
                    (if (paletteLoadedPresent.value) " · stored" else " · empty / tombstone"), t)
                if (paletteLoadedPresent.value) {
                    Caption("Verified stored stops: " + paletteLoadedStops.value, t)
                    Pill("Copy CORE stops into editor", t) { stopsText = paletteLoadedStops.value }
                }
            }
            Caption(paletteTransferMessage.value, t)
            Caption("Uploading a custom palette does not prove live support for any selected effect. " +
                "Unsupported effect/palette combinations stay local until CORE advertises them; " +
                "only CORE frame snapshots can verify logical RGB output.", t)
        }
        if (deleteConfirm) AlertDialog(containerColor=t.surface, 
            onDismissRequest = { deleteConfirm = false },
            title = { Text("Delete stored CORE palette?") },
            text = { Text("This writes a revision tombstone to CORE flash. The palette must not be active or referenced.") },
            confirmButton = { Pill("Delete from CORE", t, true) {
                deleteConfirm = false
                if (matchesReadback && ble.deletePalette(slot!!, paletteLoadedRevision.longValue)) {
                    paletteLoadedSlot.intValue = -1
                    paletteTransferMessage.value = "Delete requested · awaiting tombstone readback"
                    invalidateCoreFrame()
                } else paletteTransferMessage.value = "Delete rejected; reload slot and check CORE inputs"
            } },
            dismissButton = { Pill("Cancel", t) { deleteConfirm = false } }
        )
    }

    @Composable
    private fun UiIcon(kind: String, color: Color) {
        Canvas(Modifier.size(18.dp)) {
            val u=size.width/24f
            val w=1.8f*u
            fun line(x: Float,y: Float,xx: Float,yy: Float) =
                drawLine(color,Offset(x*u,y*u),Offset(xx*u,yy*u),w)
            when(kind) {
                "bluetooth" -> { line(11f,2f,11f,22f);line(11f,2f,18f,8f)
                    line(18f,8f,5f,18f);line(5f,6f,18f,16f);line(18f,16f,11f,22f) }
                "shield" -> { val p=Path().apply { moveTo(12*u,2*u);lineTo(21*u,6*u)
                    lineTo(20*u,15*u);quadraticTo(18*u,21*u,12*u,23*u)
                    quadraticTo(6*u,21*u,4*u,15*u);lineTo(3*u,6*u);close() }
                    drawPath(p,color,style=Stroke(w));line(8f,12f,11f,15f);line(11f,15f,16f,9f) }
                "chevron" -> { line(9f,4f,16f,12f);line(16f,12f,9f,20f) }
                "down" -> { line(5f,9f,12f,16f);line(12f,16f,19f,9f) }
                "up" -> { line(5f,15f,12f,8f);line(12f,8f,19f,15f) }
                "pause" -> { drawCircle(color);drawLine(Color.Black,Offset(10*u,8*u),Offset(10*u,16*u),w)
                    drawLine(Color.Black,Offset(14*u,8*u),Offset(14*u,16*u),w) }
                "play" -> { drawCircle(color,style=Stroke(w));val p=Path().apply {
                    moveTo(10*u,7*u);lineTo(17*u,12*u);lineTo(10*u,17*u);close() };drawPath(p,color) }
                "refresh", "reset" -> { drawArc(color,40f,290f,false,style=Stroke(w))
                    line(20f,2f,20f,8f);line(20f,8f,14f,8f) }
                "settings" -> { line(2f,7f,22f,7f);line(2f,17f,22f,17f)
                    drawCircle(color,3*u,Offset(8*u,7*u),style=Stroke(w))
                    drawCircle(color,3*u,Offset(16*u,17*u),style=Stroke(w)) }
                "controller" -> { line(5f,4f,19f,4f);line(5f,4f,2f,10f)
                    line(19f,4f,22f,10f);line(2f,10f,22f,10f);line(3f,15f,21f,15f);line(4f,20f,20f,20f) }
                "firmware" -> { drawRect(color,Offset(5*u,5*u),androidx.compose.ui.geometry.Size(14*u,14*u),style=Stroke(w))
                    for(i in listOf(8f,16f)){line(i,1f,i,5f);line(i,19f,i,23f);line(1f,i,5f,i);line(19f,i,23f,i)} }
                "appearance" -> { drawCircle(color,9*u,Offset(12*u,12*u),style=Stroke(w))
                    for(pt in listOf(Offset(8*u,8*u),Offset(14*u,6*u),Offset(18*u,11*u),Offset(7*u,14*u)))
                        drawCircle(color,1.3f*u,pt) }
            }
        }
    }
    @Composable
    private fun IconAction(label: String, kind: String, t: Tone, action: () -> Unit) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(99.dp))
            .semantics { contentDescription = label }.clickable(onClick = action),
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(18.dp)) {
                val u = size.width / 24f
                if (kind == "stop") {
                    drawRect(t.fg,Offset(5*u,5*u),androidx.compose.ui.geometry.Size(14*u,14*u))
                } else if (kind == "edit") {
                    val p = Path().apply {
                        moveTo(4*u, 16*u); lineTo(16*u, 4*u); lineTo(20*u, 8*u)
                        lineTo(8*u, 20*u); lineTo(3*u, 21*u); close()
                    }
                    drawPath(p, t.muted, style = Stroke(1.8f*u))
                    drawLine(t.muted, Offset(13*u,7*u), Offset(17*u,11*u), 1.8f*u)
                } else {
                    drawLine(t.muted,Offset(5*u,7*u),Offset(19*u,7*u),2*u)
                    drawLine(t.muted,Offset(9*u,4*u),Offset(15*u,4*u),2*u)
                    drawLine(t.muted,Offset(7*u,9*u),Offset(8*u,20*u),2*u)
                    drawLine(t.muted,Offset(17*u,9*u),Offset(16*u,20*u),2*u)
                    drawLine(t.muted,Offset(8*u,20*u),Offset(16*u,20*u),2*u)
                }
            }
        }
    }
    @Composable
    private fun SettingsRow(label: String, subtitle: String, t: Tone,
                            actionLabel: String = "›", rowHeight: Int = 59, action: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = rowHeight.dp)
            .then(if(label=="Firmware") Modifier.clickable(onClick=action) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiIcon(when(label) { "Controller" -> "bluetooth"; "Authorization" -> "shield"
                "Active Controller" -> "controller"; "Appearance" -> "appearance"
                "Firmware" -> "firmware"; else -> "reset" },t.muted)
            Column(Modifier.weight(1f)) {
                Text(label, color = t.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Caption(subtitle, t)
            }
            if(actionLabel=="›") Box(Modifier.size(40.dp).clickable(onClick=action)
                .semantics { contentDescription="Open " + label },contentAlignment=Alignment.Center) {
                UiIcon("chevron",t.muted)
            } else Pill(actionLabel, t, enabled=actionLabel!="Authorize" || (ble.isConnected() && !ble.canControl()), strong=actionLabel=="Connect", action = action)
        }
    }
    @Composable
    private fun SettingsPage(t: Tone, changePage: (Int) -> Unit,
                             light: Boolean, toggleAppearance: () -> Unit) {
        Title("Settings", t)
        var appearance by remember { mutableStateOf(false) }
        var diagnostics by remember { mutableStateOf(false) }
        Panel(t) {
            Text("App Preferences", color=t.fg, fontSize=16.sp, fontWeight=FontWeight.Bold)
            SettingsRow("Appearance", if(light) "Light mode" else "Dark mode", t, rowHeight=52) { appearance = !appearance }
            if(appearance) Pill(if(light) "Dark mode" else "Light mode",t) { toggleAppearance() }
        }
        Panel(t) {
            Text("System", color=t.fg, fontSize=16.sp, fontWeight=FontWeight.Bold)
            SettingsRow("Firmware", firmwareVersion.value ?: "Version unavailable", t, rowHeight=46) { diagnostics = !diagnostics }
            panelSyncWarning.value?.let { warning ->
                Caption("Synchronization warning · " + warning, t)
                Caption(panelStatusSummary.value, t)
            }
        }
        Panel(t) {
            Title("Local project", t)
            var name by remember(projectLoadRevision.intValue) { mutableStateOf(project.name()) }
            Field(name,"Project name",t) {
                name=it
                if(it.trim().isNotEmpty()) {
                    if (project.name(it)) refresh()
                    else name = project.name() // restore last committed value
                }
            }
            Caption("Custom settings and presets saved on this phone.",t)
            Pill("Export design JSON", t) { exporter.launch("opentail-project.json") }
            Pill("Import design JSON", t) { importer.launch(arrayOf("application/json", "text/plain")) }
        }
        if(diagnostics) SettingsDiagnostics(t, changePage)
    }
    @Composable
    private fun SettingsDiagnostics(t: Tone, changePage: (Int) -> Unit) {
        Title("Firmware", t)
        Panel(t) {
            Text("Bluetooth · " + ble.connectionPhase(), color = t.fg)
            Caption(bleMessage.value, t)
            Caption("Owner access reconnects automatically. Set an optional PIN from Home.", t)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnectPill {
                    foundDevices.clear()
                    ble.connectFromApp(prefs.getString("preferred_ble_address", null))
                }
                Pill("Preview Offline", t) {
                    enterOfflinePreview()
                    changePage(1)
                }
            }
            foundDevices.forEach { (address, label) ->
                Pill(label + " · Connect", t) { ble.connectFoundDevice(address) }
            }
            Pill("Read supported effects", t) { ble.readFxCapabilities() }
            Caption(supportedIds.value.size.toString() + " effects reported by connected CORE", t)
            Caption("Every editor is live. When BLE is authorized, effect gestures automatically preview on existing CORE zones (until changed or stopped, max 24/255).", t)
            if (ble.canControl() && supportedIds.value.isNotEmpty()) {
                Caption(if (liveArmed.value) "CORE playback active" else "CORE playback ready on next edit", t)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf("Both" to 3, "OUT 1" to 1, "OUT 2" to 2)
                        .forEach { (label, mask) ->
                            Pill(label, t, liveChainMask.intValue == mask) {
                                liveChainMask.intValue = mask
                                offlinePreview.value = false
                                previewCurrentEffect()
                            }
                        }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("All zones", t, liveZoneMask.intValue == 255) {
                        liveZoneMask.intValue = 255
                        offlinePreview.value = false
                        previewCurrentEffect()
                    }
                    (0 until 8).forEach { zone ->
                        val mask = 1 shl zone
                        Pill("Zone " + (zone + 1), t, liveZoneMask.intValue == mask) {
                            liveZoneMask.intValue = mask
                            offlinePreview.value = false
                            previewCurrentEffect()
                        }
                    }
                }
            } else Caption("Offline design updates instantly. Connect and authorize CORE to preview supported effects on LEDs.", t)
            Caption("Changing zone boundaries and individual pixels on hardware requires a firmware volatile-preview command; Android does not flash NVS on each edit.", t)
        }
        var mappingExpanded by remember { mutableStateOf(false) }
        Pill("Input mapping",t) { mappingExpanded=!mappingExpanded }
        if(mappingExpanded) CoreTriggerMappingPage(t)
        CorePaletteTransferPanel(t)
    }
    @Composable
    private fun HardwareOutputEditor(t: Tone) {
        val outputLimit = PanelV4DraftCodec.MAX_LEDS
        val index = captureOutput.intValue
        val outputToolsOpen=layoutAdvancedOpen.value
        var choosingOutput by remember { mutableStateOf(false) }
        val authorized=remember(bleMessage.value) { ble.canConfigure() }
        val editorLayout=outputLayouts[index]
        LaunchedEffect(index,authorized,editorLayout!=null) {
            if(!authorized||editorLayout!=null)return@LaunchedEffect
            val deadline=SystemClock.elapsedRealtime()+20_000L
            var reads=0
            while(ble.canConfigure() && outputLayouts[index]==null &&
                SystemClock.elapsedRealtime()<deadline) {
                val lastRead=ble.lastConfirmedPanelSnapshot(index)
                if(ble.canReadPanelPreview() && !ble.panelSnapshotPending(index) &&
                    (lastRead==null||lastRead.pending||!lastRead.persistent)) {
                    if(reads>=2)break
                    if(ble.readPanelLaneSnapshot(index)) {
                        reads++
                        outputLoadStatus[index]="loading"
                    }
                }
                delay(250)
            }
            if(outputLayouts[index]==null)outputLoadStatus[index]="busy"
        }
        fun outputTab(which:Int):String {
            // Selection identifies the SAVED controller lane. An unsaved local
            // draft can be 522 LEDs while the actual saved O2 remains zero.
            // Never borrow a hardware RMT buffer budget or an editor value.
            val savedPixels=PanelV4DraftCodec.savedSelectorPixels(outputs[which])
            return "O"+(which+1)+" · "+savedPixels+" LEDs"
        }
        // String snapshots make edits observable without mutating the last
        // confirmed hardware readback. A failed save cannot masquerade as NVS.
        var draftText by remember(index, outputReadbackEpoch[index]) {
            // Do not discard unsaved edits when BLE resets or the screen changes.
            // A verified output reply advances the epoch and replaces the draft.
            mutableStateOf(outputDrafts[index] ?: outputs[index]?.toString() ?: JSONObject()
                .put("name","Pixel OUT "+(index+1)).put("pixels",0)
                .put("color_order","GRB").put("zones",JSONArray()).toString())
        }
        var structureVersion by remember(index, outputReadbackEpoch[index]) { mutableIntStateOf(0) }
        val draft = runCatching { JSONObject(draftText) }.getOrNull()
        fun edit(change: (JSONObject) -> Unit) {
            runCatching {
                val updated = JSONObject(draftText)
                change(updated)
                draftText = updated.toString()
                outputDrafts[index] = draftText
                outputDirty[index] = true
            }.onFailure { outputMessage.value = "Invalid draft: " + (it.message ?: "input") }
        }
        // An imported v4 range map is authoritative geometry. Validate the
        // full candidate before publishing a local edit, so overlap errors
        // cannot silently replace an accepted multi-panel configuration.
        fun applyPhysicalRanges(next: JSONObject): Boolean {
            val confirmed=ble.lastConfirmedPanelSnapshot(index)
            if(confirmed==null) {
                outputMessage.value="Read this output's Panel v4 configuration before changing physical ranges"
                return false
            }
            val error=runCatching {
                val wire=PanelV4DraftCodec.encode(index,next,confirmed)
                val desired=GeometryTransactionManager.fromV4SaveCandidate(index,wire)
                val accepted=if(panelGeometryActiveLane==index)
                    panelGeometryAppliedMapping?.lane(index) else null
                val base=accepted ?: GeometryTransactionManager.fromV4SaveCandidate(
                    index,confirmed.wire)
                // Validate the actual firmware v2 transition, not just the
                // durable map. Invalid reorder/alias moves stay out of RAM
                // and never partially change a controller.
                desired.descriptorBatches(base,ble.panelUpdateMtu())
            }.exceptionOrNull()
            if(error!=null) {
                outputMessage.value="Physical range unchanged: "+(error.message ?: "invalid geometry")
                return false
            }
            if(next.toString()==draftText)return true
            draftText=next.toString()
            outputDrafts[index]=draftText
            outputDirty[index]=true
            layoutLiveEditPending.value=true
            structureVersion++
            refresh() // volatile preview; persistence still uses the one Save
            return true
        }
        // Generic live zone cursor logic. Updating any zone recomputes the
        // output's active allocation and every downstream start automatically.
        // This changes draft RAM only; NVS still requires confirmed Save.
        fun adjustZone(zoneIndex: Int, newLength: Int) {
            if (newLength !in 0..outputLimit) {
                outputMessage.value = "Zone pixel count must be 0–$outputLimit"
                return
            }
            val current=runCatching { JSONObject(draftText) }.getOrNull() ?: return
            if(current.optBoolean("v4_advanced",false)) {
                val next=JSONObject(current.toString())
                val part=next.optJSONArray("zones")?.optJSONObject(zoneIndex)
                var ranges=part?.optJSONArray("ranges")
                if(part==null) {
                    outputMessage.value="Unknown advanced physical section"
                    return
                }
                if(ranges==null||ranges.length()==0) {
                    if(newLength==0)return
                    // Newly added sections start locally at zero LEDs. v2
                    // cannot create an empty Zone, so allocate a real range
                    // only after the owner explicitly enters its LED count.
                    val occupied=mutableListOf<Pair<Int,Int>>()
                    val all=next.getJSONArray("zones")
                    for(z in 0 until all.length())if(z!=zoneIndex) {
                        val rs=all.getJSONObject(z).optJSONArray("ranges") ?: continue
                        for(r in 0 until rs.length()) {
                            val one=rs.getJSONObject(r)
                            occupied.add(one.getInt("start") to
                                (one.getInt("start")+one.getInt("count")))
                        }
                    }
                    var start=0
                    while(start+newLength<=outputLimit) {
                        val conflict=occupied.firstOrNull { (lo,hi) ->
                            start<hi && lo<start+newLength
                        } ?: break
                        start=conflict.second
                    }
                    if(start+newLength>outputLimit) {
                        outputMessage.value="No nonoverlapping physical space for this section"
                        return
                    }
                    ranges=JSONArray().put(JSONObject()
                        .put("start",start).put("count",newLength))
                    part.put("ranges",ranges).put("flags",0).put("pixels",newLength)
                    next.put("pixels",maxOf(next.optInt("pixels",0),start+newLength))
                    applyPhysicalRanges(next)
                    return
                }
                val old=part.optInt("pixels",0)
                val last=ranges.getJSONObject(ranges.length()-1)
                val count=last.getInt("count")+(newLength-old)
                if(count<=0) {
                    outputMessage.value="Use Remove zone or edit a nonempty range; no zero-length v4 range can be sent"
                    return
                }
                val end=last.getInt("start")+count
                if(end>outputLimit) {
                    outputMessage.value="Physical range would exceed the 2000-pixel output limit"
                    return
                }
                last.put("count",count)
                part.put("pixels",newLength)
                next.put("pixels",maxOf(current.getInt("pixels"),end))
                applyPhysicalRanges(next) // preserve all other starts, gaps, Panels and IDs
                return
            }
            val before=draftText
            var changed=false
            edit { next ->
                val arr=next.getJSONArray("zones")
                if(zoneIndex !in 0 until arr.length())return@edit
                val others=(0 until arr.length())
                    .filter { it != zoneIndex }.sumOf { arr.getJSONObject(it).getInt("pixels") }
                val total=others+newLength
                if(total !in 0..outputLimit) {
                    outputMessage.value = "Total would exceed the $outputLimit LED output limit"
                    return@edit
                }
                arr.getJSONObject(zoneIndex).put("pixels",newLength)
                next.put("pixels",total)
                changed=true
            }
            if(changed) {
                val local=(0 until project.zoneCount()).mapNotNull { project.zone(it) }
                    .firstOrNull { it.optInt("physicalOutput",-1)==index &&
                        it.optInt("physicalSection",-1)==zoneIndex }
                if(local!=null) {
                    val ok=project.editZone(local.optString("id"),local.optString("name"),
                        newLength,local.optBoolean("reverse",false))
                    if(!ok) {
                        draftText=before
                        outputDrafts[index]=before
                        outputMessage.value="Local design zone could not be saved; draft retained"
                        return
                    }
                }
                // Live controller geometry also exists without a matching local
                // project zone (for example after reinstall and readback).
                layoutLiveEditPending.value=true
                refresh() // coalesced volatile controller preview
            }
        }
        fun adjustOutput(newTotal: Int) {
            if(newTotal !in 0..outputLimit) {
                outputMessage.value = "Output pixel count must be 0–$outputLimit"
                return
            }
            val existing=runCatching { JSONObject(draftText) }.getOrNull() ?: return
            if(newTotal==0) {
                if(existing.optInt("pixels",0)!=0) {
                    if(ble.supportsPanelResizeUpdate())
                        applyPhysicalRanges(PanelV4DraftCodec.zeroDraft(existing))
                    else outputMessage.value="Update controller firmware to set a configured output to zero live"
                }
                return
            }
            if(existing.optBoolean("v4_advanced",false)) {
                val next=JSONObject(existing.toString()).put("pixels",newTotal)
                applyPhysicalRanges(next) // capacity is NOT the sum of discontiguous ranges
                return
            }
            val arr=runCatching { JSONObject(draftText).getJSONArray("zones") }.getOrNull()?:return
            if(arr.length()==0) {
                if(newTotal==0)return
                // Explicitly entering an output length creates its first
                // section, never a synthetic one-pixel default.
                val label="Zone 1"
                val position=project.zoneCount()
                if(!project.addZoneAt(label,newTotal,position)) {
                    outputMessage.value="Could not create the first local zone"
                    return
                }
                val id=project.zone(position)?.optString("id").orEmpty()
                if(id.isEmpty() || !project.mapZoneToOutputSlot(id,index,0)) {
                    outputMessage.value="First section could not acquire a valid output and Panel identity; no live mapping sent"
                    return
                }
                val section=project.zone(position) ?: return
                val panelAlias=section.optInt("physicalPanelId",0)
                val panelName=section.optString("physicalPanelName","")
                if(panelAlias !in 1..127 || panelName.isBlank()) {
                    outputMessage.value="First section needs a valid Panel identity"
                    return
                }
                edit {
                    val panelFull=it.optInt("panel_id",0).takeIf { id -> id>0 } ?: (0x8000 or panelAlias)
                    val zoneFull=0x4000 or (129+index*8)
                    it.put("panel_id",panelFull).put("panel_name",it.optString("panel_name",panelName))
                    it.getJSONArray("zones").put(JSONObject()
                        .put("id",zoneFull).put("panel_id",panelFull)
                        .put("name",label).put("pixels",newTotal).put("role","unassigned"))
                    it.put("pixels",newTotal)
                }
                structureVersion++
                layoutLiveEditPending.value=true
                refresh()
                return
            }
            val others=(0 until arr.length()-1).sumOf { arr.getJSONObject(it).getInt("pixels") }
            if(newTotal>=others)adjustZone(arr.length()-1,newTotal-others)
            else outputMessage.value =
                "Cannot set total below $others LEDs already assigned to other zones"
        }

        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Output",color=t.fg,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                Pill(outputTab(index)+"  ▼",t,true) { choosingOutput=!choosingOutput }
            }
            if(choosingOutput) Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Pill(outputTab(0),t,index==0) {
                    captureOutput.intValue=0
                    activateLaneState(0)
                    choosingOutput=false
                    liveChainMask.intValue=1
                    lastAutoGeometryRefresh.intValue=-1
                    if(outputDirty[0]==true)layoutLiveEditPending.value=true
                    invalidateCoreFrame()
                }
                Pill(outputTab(1),t,index==1) {
                    captureOutput.intValue=1
                    activateLaneState(1)
                    choosingOutput=false
                    liveChainMask.intValue=2
                    lastAutoGeometryRefresh.intValue=-1
                    if(outputDirty[1]==true)layoutLiveEditPending.value=true
                    invalidateCoreFrame()
                }
            }
            val currentName=runCatching { JSONObject(draftText).optString("name") }.getOrDefault("")
            Caption("O"+(index+1)+" · "+currentName.ifBlank { "Unnamed output" },t)
            if(outputs[index]==null && ble.canConfigure()) {
                if(outputLoadStatus[index]=="loading")
                    Caption("Reading saved output…",t)
                else Caption("Saved output unavailable. Draft is retained; Save requires confirmed readback.",t)
            } else if(outputs[index]==null) Caption("Not connected · local draft retained",t)
            else Caption("Saved controller output · "+
                outputs[index]!!.optInt("pixels",0)+" LEDs",t)
            if(outputDirty[index]==true) {
                val localCount=runCatching { JSONObject(draftText).optInt("pixels",0) }.getOrDefault(0)
                Caption("Unsaved draft · "+localCount+" LEDs (not saved to controller)",t)
                if(outputs[index]!=null) Pill("Discard O"+(index+1)+" local edits",t,
                    enabled=savingOutput.intValue<0) {
                    // Owner action only. Never write NVS, reset firmware or cancel
                    // another lane's physical preview. A live lease must be
                    // explicitly ended before its local draft can be discarded.
                    activateLaneState(index)
                    val manager=ble.panelGeometryManager(index)
                    val active=panelGeometryMapping!=null ||
                        (manager!=null && manager.state()!=GeometryTransactionManager.State.READY)
                    if(active) {
                        outputMessage.value="Finish or cancel O"+(index+1)+
                            " live preview before discarding local edits."
                    } else {
                        val confirmed=outputs[index]
                        if(confirmed==null) {
                            outputMessage.value="Read this output from the controller before discarding."
                        } else {
                            outputDrafts[index]=confirmed.toString()
                            outputDirty[index]=false
                            outputReadbackEpoch[index]=(outputReadbackEpoch[index]?:0)+1
                            if(captureOutput.intValue==index)layoutLiveEditPending.value=false
                            outputMessage.value="Discarded O"+(index+1)+
                                " local edits; saved controller output is unchanged."
                        }
                    }
                }
            }
            if(savingOutput.intValue<0 && outputMessage.value.isNotBlank())
                Caption(outputMessage.value.replace("CORE","controller"),t)
            if(outputToolsOpen) Pill("Test Solid Red · O"+(index+1),t,
                enabled=ble.canControl()) {
                testSavedOutputSolidRed(index)
            }
            if(outputToolsOpen) Caption(
                "Solid Red targets any configured section. A vehicle-trigger role and Save are not prerequisites; controller acceptance is required.",t)
            // Firmware's existing authenticated 0xAA diagnostic drives just
            // physical pixel zero for two seconds, even if the saved role is Off.
            // It never saves, reboots or creates a zone.
            if(outputToolsOpen) Pill("Check first LED · O"+(index+1),t,
                enabled=ble.canProbeFirstPixel()) {
                if(ble.probeFirstPixel(index))
                    outputMessage.value="Checking first LED on O"+(index+1)+
                        " (white, 2 seconds) · waiting for controller ATT result"
            }
        }
        if (draft == null) return
        val zones = draft.optJSONArray("zones") ?: JSONArray()
        val pixelCount = draft.optInt("pixels", 0)
        // The currently edited draft, not old controller readback, owns these cards.
        SideEffect { layoutDraftZoneCounts[index] = zones.length() }
        var selectedZone by remember(index) { mutableIntStateOf(0) }
        var choosingZone by remember(index) { mutableStateOf(false) }
        val authoritativeMap = runCatching {
            ble.lastConfirmedPanelSnapshot(index)?.let { PanelPreviewProtocol.MapIdentity.parse(it) }
        }.getOrNull()
        var pendingRemoveSection by remember(index) { mutableIntStateOf(-1) }
        var confirmingStartFresh by remember(index) { mutableStateOf(false) }
        val assigned = (0 until zones.length()).sumOf { zones.optJSONObject(it)?.optInt("pixels", 0) ?: 0 }
        var outputCountText by remember(index, outputReadbackEpoch[index]) {
            mutableStateOf(pixelCount.toString())
        }
        LaunchedEffect(index,pixelCount) { outputCountText=pixelCount.toString() }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("LED count · O" + (index + 1), color=t.fg,fontWeight=FontWeight.SemiBold)
            Field(draft.optString("name"), "Output name", t) { value ->
                edit { it.put("name", value) }
            }
            Field(outputCountText, "Pixel count", t) { value ->
                outputCountText = value.filter(Char::isDigit).take(5)
                outputCountText.toIntOrNull()?.let(::adjustOutput)
            }
            if(outputCountText.toIntOrNull()!=null && outputCountText.toIntOrNull()!=pixelCount)
                Caption("Typed total has not been applied; check the other zone allocations.",t)
            if(outputToolsOpen) {
                ValueSlider("Total output pixels", pixelCount.coerceIn(0, outputLimit), outputLimit, t) { newCount ->
                    adjustOutput(newCount.coerceAtLeast(0))
                    outputCountText = JSONObject(draftText).optInt("pixels",pixelCount).toString()
                }
            }
            // Restore the approved pixel +/- controls beside the draft
            // slider. These change only RAM; Save still requires confirmation.
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                PixelStepPill("−",t) {
                    val n=(pixelCount-1).coerceAtLeast(0)
                    adjustOutput(n)
                    outputCountText=JSONObject(draftText).optInt("pixels",pixelCount).toString()
                }
                PixelStepPill("+",t) {
                    val n=(pixelCount+1).coerceAtMost(outputLimit)
                    adjustOutput(n)
                    outputCountText=JSONObject(draftText).optInt("pixels",pixelCount).toString()
                }
            }
            // One Save, positioned with the LED count rather than below
            // diagnostics and every zone editor. Never claim success pre-readback.
            var validationError=""
            val valid=try {
                val authoritative=editorLayout
                if(authoritative==null)false
                else if(outputCountText.toIntOrNull()!=pixelCount) {
                    validationError="Apply a valid LED count before saving."
                    false
                } else { PanelV4DraftCodec.encode(index,draft,authoritative);true }
            } catch(ex:Exception) {
                validationError=ex.message ?: "Invalid output configuration"
                false
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Pill(if (savingOutput.intValue == index) "Saving…" else "Save",t,true,
                    enabled=valid && savingOutput.intValue<0 &&
                        ble.canConfigure() && outputs[index]!=null) {
                    // A second tap can execute before Compose recomposes the
                    // disabled button. Never enqueue a duplicate durable Save.
                    if(savingOutput.intValue>=0 || panelSaveQueuedLane>=0 ||
                        panelSaveSubmittedDrafts.containsKey(index)) {
                        outputMessage.value="Saving…"
                        return@Pill
                    }
                    try {
                        val saved=editorLayout ?: return@Pill
                        val frozen=JSONObject(draftText)
                        if(outputCountText.toIntOrNull()!=frozen.getInt("pixels")) {
                            outputMessage.value="Apply a valid LED count before saving."
                            return@Pill
                        }
                        PanelV4DraftCodec.encode(index,frozen,saved)
                        if(!ble.canConfigure()) outputMessage.value="Not authorized"
                        else {
                            // Freeze this owner's Save request. UPDATE ACKs
                            // may still be in flight; queue once, never re-Save
                            // after GATT 133 or an uncertain controller ACK.
                            ble.setPanelSaveIntent(index)
                            savingOutput.intValue=index
                            panelSaveQueuedLane=index
                            panelSaveQueuedDraft=draftText
                            panelSaveDraftBase=saved
                            panelSaveQueuedStartedMs=SystemClock.elapsedRealtime()
                            panelSaveTapMs=panelSaveQueuedStartedMs
                            panelSaveLastStep=""
                            panelIdleSaveRecovery=null
                            panelBeginRereadLane=-1
                            panelGeometryEpoch.intValue++ // keeps bounded Save admission checks alive
                            outputMessage.value="Saving…"
                            activateLaneState(index)
                            pumpPanelQueuedSave()
                        }
                    } catch(ex:Exception) {
                        if(panelSaveQueuedLane==index)
                            endQueuedSaveWithoutWrite(index,"candidate validation: "+(ex.message?:"invalid draft"))
                        else outputMessage.value="Save rejected: "+(ex.message ?: "invalid draft")
                    }
                }
                Caption(if(!valid) {
                    if(editorLayout==null)
                        if(outputLoadStatus[index]=="busy") "Couldn't read the layout. Reconnect to try again." else "Reading layout…"
                    else validationError
                } else if(outputs[index]==null) "Loading controller…" else
                    if(outputDirty[index]==true) "Unsaved" else "Controller confirmed",t)
            }
            // Detailed configuration and diagnostics share Layout's single More disclosure.
        }
        if(zones.length()>0) {
            val current=selectedZone.coerceIn(0,zones.length()-1)
            Pill("Zone: " + zones.optJSONObject(current)?.optString("name","Zone " + (current+1)) +
                "  ▼",t,choosingZone) { choosingZone=!choosingZone }
            if(choosingZone) Column(Modifier.fillMaxWidth().heightIn(max=280.dp)
                .verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(5.dp)) {
                for(choice in 0 until zones.length()) {
                    val part=zones.optJSONObject(choice) ?: continue
                    Pill((if(choice==current) "✓  " else "") +
                        part.optString("name","Zone " + (choice+1)) +
                        " · " + part.optInt("pixels",0) + " LEDs",t,choice==current) {
                        selectedZone=choice; choosingZone=false
                    }
                }
            }
        }
        var cursor = 0
        for (i in 0 until zones.length()) {
            val zone = zones.optJSONObject(i) ?: continue
            val from = cursor
            val count = zone.optInt("pixels", 0)
            cursor += count
            if(i != selectedZone.coerceIn(0,zones.length()-1)) continue
            var zoneCountText by remember(index, i, outputReadbackEpoch[index], structureVersion) {
                mutableStateOf(count.toString())
            }
            LaunchedEffect(index,i,count) { zoneCountText=count.toString() }
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                val coreZone=authoritativeMap?.zones?.getOrNull(i)
                val corePanel=authoritativeMap?.panels?.firstOrNull { it.id==coreZone?.panelId }
                Text("Zone "+(i+1)+" · "+zone.optString("name","Unnamed"),color=t.fg,fontWeight=FontWeight.SemiBold)
                if(outputToolsOpen && coreZone!=null)
                    Caption("Controller identities · Panel " + coreZone.panelId +
                        " · Zone " + coreZone.id,t)
                if(outputToolsOpen) Caption("Start " + from + " · end " +
                    (if(count>0) cursor-1 else "empty") + " · next " + cursor,t)
                val linkedId=(0 until project.zoneCount()).firstOrNull { localIndex ->
                    val local=project.zone(localIndex)
                    local?.optInt("physicalOutput",-1)==index &&
                        local.optInt("physicalSection",-1)==i
                }?.let { project.zone(it)?.optString("id") }
                val linkedIndex=(0 until project.zoneCount()).firstOrNull {
                    project.zone(it)?.optString("id")==linkedId
                }
                val linkedName=linkedIndex?.let { project.zone(it)?.optString("name") }
                Field(zone.optString("name"), "Zone name", t) { value ->
                    edit { it.getJSONArray("zones").getJSONObject(i).put("name", value) }
                    val local=linkedIndex?.let { project.zone(it) }
                    if(local!=null && value.trim().isNotEmpty()) {
                        if(project.editZone(local.optString("id"),value,
                            local.optInt("length",0),local.optBoolean("reverse",false))) refresh()
                        else outputMessage.value="Zone name was not saved to the local project"
                    }
                }
                Field(zoneCountText, "Zone pixel count", t) { value ->
                    zoneCountText = value.filter(Char::isDigit).take(5)
                    zoneCountText.toIntOrNull()?.let { n ->
                        adjustZone(i, n)
                        outputCountText = JSONObject(draftText).optInt("pixels", 0).toString()
                    }
                }
                if(zoneCountText.toIntOrNull()!=null && zoneCountText.toIntOrNull()!=count)
                    Caption("Typed zone length is not applied; check the output LED limit.",t)
                if(outputToolsOpen) {
                    // One precise offset control, not another zone editor.
                    // For imported multi-range Zones, choose the existing slot
                    // without creating, flattening or reordering the others.
                    val storedRanges=zone.optJSONArray("ranges")
                    val slots=storedRanges?.length()?.takeIf { it>0 } ?: 1
                    var selectedRange by remember(index,i) { mutableIntStateOf(0) }
                    if(slots>1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        for(slot in 0 until slots)
                            Pill("Range "+(slot+1),t,slot==selectedRange) {
                                selectedRange=slot
                            }
                    }
                    val slot=selectedRange.coerceIn(0,slots-1)
                    val rangeStart=storedRanges?.optJSONObject(slot)?.optInt("start",from) ?: from
                    ValueSlider("Start pixel · zero-based",rangeStart.coerceIn(0,outputLimit),
                        outputLimit,t) { nextStart ->
                        val next=JSONObject(draftText)
                        val all=next.getJSONArray("zones")
                        if(!next.optBoolean("v4_advanced",false)) {
                            var offset=0
                            for(z in 0 until all.length()) {
                                val section=all.getJSONObject(z)
                                val length=section.optInt("pixels",0)
                                if(length<=0) {
                                    outputMessage.value="Configure each section's LED count before setting a manual offset"
                                    return@ValueSlider
                                }
                                section.put("ranges",JSONArray().put(JSONObject()
                                    .put("start",offset).put("count",length)))
                                offset+=length
                            }
                            next.put("v4_advanced",true)
                        }
                        val item=all.getJSONObject(i).getJSONArray("ranges").getJSONObject(slot)
                        val end=nextStart+item.getInt("count")
                        if(end>outputLimit) {
                            outputMessage.value="Physical range would exceed the 2000-pixel output limit"
                            return@ValueSlider
                        }
                        item.put("start",nextStart)
                        next.put("pixels",maxOf(next.optInt("pixels",0),end))
                        if(applyPhysicalRanges(next))
                            outputCountText=next.getInt("pixels").toString()
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    PixelStepPill("−",t) {
                        val n=(count-1).coerceAtLeast(0)
                        adjustZone(i,n)
                        zoneCountText=JSONObject(draftText).getJSONArray("zones").getJSONObject(i).getInt("pixels").toString()
                        outputCountText=JSONObject(draftText).optInt("pixels",0).toString()
                    }
                    PixelStepPill("+",t) {
                        val n=(count+1).coerceAtMost(outputLimit)
                        adjustZone(i,n)
                        zoneCountText=JSONObject(draftText).getJSONArray("zones").getJSONObject(i).getInt("pixels").toString()
                        outputCountText=JSONObject(draftText).optInt("pixels",0).toString()
                    }
                }
                if(outputToolsOpen) {
                // Bidirectional association: choose a design zone here, or
                // choose its physical output/section from the expanded design card.
                var choosingDesign by remember(index,i) { mutableStateOf(false) }
                Pill("Design zone: " + (linkedName ?: "Unassigned"),t) {
                    choosingDesign=!choosingDesign
                }
                if(choosingDesign) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        for(localIndex in 0 until project.zoneCount()) {
                            val local=project.zone(localIndex) ?: continue
                            val localId=local.optString("id")
                            Pill(local.optString("name"),t,localId==linkedId) {
                                val newPixels=local.optInt("length",0)
                                val newTotal=pixelCount-count+newPixels
                                if(newPixels !in 0..outputLimit || newTotal !in 0..outputLimit) {
                                    outputMessage.value="Design zone does not fit this physical output"
                                } else if(project.mapZoneToOutputSlot(localId,index,i)) {
                                    // Update only the editable BLE draft; physical
                                    // outputs do not change until confirmed Save.
                                    edit { next ->
                                        val part=next.getJSONArray("zones").getJSONObject(i)
                                        part.put("name",local.optString("name"))
                                            .put("pixels",newPixels)
                                        next.put("pixels",newTotal)
                                    }
                                    zoneCountText=newPixels.toString()
                                    outputCountText=newTotal.toString()
                                    choosingDesign=false
                                    structureVersion++
                                    refresh()
                                } else outputMessage.value="Could not save local output assignment"
                            }
                        }
                    }
                }
                if(linkedId!=null && linkedIndex!=null) {
                    val local=project.zone(linkedIndex)
                    if(local!=null) {
                        val localCount=local.optInt("length",0)
                        val reversed=local.optBoolean("reverse",false)
                        var pixelTools by remember(linkedId) { mutableStateOf(false) }
                        var selectedPixel by remember(linkedId) { mutableIntStateOf(0) }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Pill(if(reversed) "Reverse ✓" else "Reverse",t,reversed) {
                                if(project.editZone(linkedId,local.optString("name"),
                                    localCount,!reversed))refresh()
                                else outputMessage.value="Could not save reverse flag"
                            }
                            Pill(if(pixelTools) "Close pixel editor" else "Pixel editor",t) {
                                pixelTools=!pixelTools
                            }
                        }
                        if(pixelTools) {
                            Caption(project.previewZoneOffsets(linkedId,localCount),t)
                            ZoneDotPreview(t,localCount,reversed)
                            if(localCount==0) Caption("Empty zone · add LEDs before editing pixels",t)
                            else {
                                val activePixel=selectedPixel.coerceIn(0,localCount-1)
                                ValueSlider("Pixel",activePixel,(localCount-1).coerceAtLeast(1),t) {
                                    selectedPixel=it.coerceIn(0,localCount-1)
                                }
                                PaletteEditor("Pixel "+activePixel,
                                    android.graphics.Color.parseColor(project.pixelColor(linkedId,activePixel)),t) { color ->
                                    val hex=String.format("#%06X",color and 0xffffff)
                                    if(project.setPixelColor(linkedId,activePixel,hex)) refresh()
                                }
                                Pill("Clear pixel",t) {
                                    if(project.clearPixelColor(linkedId,activePixel))refresh()
                                }
                            }
                        }
                    }
                }
                // Move the physical Zone record in the same validated v4
                // draft; the old project-only arrows did not reorder CORE.
                // Existing explicit ranges stay attached to their stable Zone
                // identities, while simple contiguous drafts reflow on encode.
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(delta in intArrayOf(-1,1)) {
                        val destination=i+delta
                        Pill(if(delta<0) "Move ↑" else "Move ↓",t,
                            enabled=destination in 0 until zones.length()) {
                            val next=JSONObject(draftText)
                            val source=next.getJSONArray("zones")
                            val swapped=JSONArray()
                            for(pos in 0 until source.length()) {
                                val read=when(pos) {
                                    i -> destination
                                    destination -> i
                                    else -> pos
                                }
                                swapped.put(source.getJSONObject(read))
                            }
                            next.put("zones",swapped)
                            if(applyPhysicalRanges(next)) {
                                selectedZone=destination
                                choosingZone=false
                            }
                        }
                    }
                }
                Caption("Physical ranges preview live; Save persists the accepted layout.",t)
                }
                // Removal belongs beside Add Zone below, not in a hidden menu.
                // Destructive action is confirmed once for the unified zone.
            }
        }
        if(confirmingStartFresh) {
            AlertDialog(containerColor=t.surface,
                onDismissRequest={ confirmingStartFresh=false },
                title={ Text("Start Fresh · O"+(index+1)+"?") },
                text={ Text("Reset only this output's saved Panel v4 layout to 0 LEDs and no sections. Other outputs, trigger settings, pairing and system settings are preserved. Unsaved edits are cleared only after controller confirmation.") },
                confirmButton={ Pill("Start Fresh",t,true) {
                    confirmingStartFresh=false
                    if(ble.startFreshPanelV4(index)) {
                        savingOutput.intValue=index
                        outputMessage.value="Start Fresh requested · verifying controller revision and empty layout"
                    } else outputMessage.value="Start Fresh unavailable: finish the current operation and read Panel v4"
                }},
                dismissButton={ Pill("Cancel",t) { confirmingStartFresh=false } })
        }
        if(pendingRemoveSection in 0 until zones.length()) {
            AlertDialog(containerColor=t.surface,
                onDismissRequest={ pendingRemoveSection=-1 },
                title={ Text("Remove this zone?") },
                text={ Text("Remove this section? Valid changes preview live; Save is required only to persist them.") },
                confirmButton={ Pill("Remove",t,true) {
                    val removal=pendingRemoveSection
                    val linked=(0 until project.zoneCount()).mapNotNull { project.zone(it) }
                        .firstOrNull { it.optInt("physicalOutput",-1)==index &&
                            it.optInt("physicalSection",-1)==removal }
                    if(linked!=null && !project.removeZone(linked.optString("id"))) {
                        outputMessage.value="Could not remove the local zone; physical draft retained"
                    } else {
                        edit {
                            val next=JSONArray()
                            val original=it.getJSONArray("zones")
                            for(j in 0 until original.length())if(j!=removal)next.put(original.get(j))
                            val remaining=(0 until next.length()).sumOf { j ->
                                next.getJSONObject(j).getInt("pixels")
                            }
                            it.put("zones",next)
                            if(!it.optBoolean("v4_advanced",false)||next.length()==0)
                                it.put("pixels",remaining)
                            // Advanced active capacity must not collapse to
                            // the assigned range sum after deleting one Zone.
                        }
                        structureVersion++
                        layoutLiveEditPending.value=true
                        refresh()
                    }
                    selectedZone=removal.coerceAtMost((zones.length()-2).coerceAtLeast(0))
                    pendingRemoveSection=-1
                } },
                dismissButton={ Pill("Cancel",t) { pendingRemoveSection=-1 } })
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(outputToolsOpen) Caption("Assigned " + assigned + " of " + pixelCount +
                " pixels · " + (pixelCount - assigned) +
                " remaining. Zero-based offsets are automatically contiguous.",t)
            if(outputToolsOpen) Caption("Draft edits are local; an active live preview streams to the controller without flash writes.",t)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if (zones.length() < 8) Pill("+ Add zone", t) {
                val newSection=zones.length()
                val label="Zone " + (newSection+1)
                val position=project.zoneCount()
                if(!project.addZoneAt(label,0,position)) {
                    outputMessage.value="Could not add local zone; current live geometry is unchanged"
                } else {
                    val id=project.zone(position)?.optString("id").orEmpty()
                    if(id.isEmpty() || !project.mapZoneToOutputSlot(id,index,newSection)) {
                        outputMessage.value="New section not mapped: Panel identity assignment rejected; no physical change sent"
                    } else {
                        val assigned=project.zone(position)
                        val panelId=assigned?.optInt("physicalPanelId",0) ?: 0
                        val panelName=assigned?.optString("physicalPanelName","") ?: ""
                        if(panelId !in 1..127 || panelName.isBlank()) {
                            outputMessage.value="New section needs a stable Panel identity before live editing"
                        } else {
                            // Reuse a free stable alias after deletes; the
                            // array position is not an identity. On an imported
                            // multi-Panel map, add to the selected existing
                            // Panel instead of manufacturing a new owner.
                            val used=(0 until zones.length()).mapNotNull { j ->
                                zones.optJSONObject(j)?.optInt("id",0)?.and(255)
                            }.toSet()
                            val alias=(129+index*8 until 137+index*8)
                                .firstOrNull { it !in used }
                            if(alias==null) {
                                outputMessage.value="No free physical Zone identity on this output"
                                return@Pill
                            }
                            val zoneId=0x4000 or alias
                            val advanced=draft.optBoolean("v4_advanced",false)
                            val parent=if(advanced) {
                                zones.optJSONObject(selectedZone.coerceIn(0,(zones.length()-1).coerceAtLeast(0)))
                                    ?.optInt("panel_id",0)?.takeIf { it>0 }
                                    ?: draft.optJSONArray("panels")?.optJSONObject(0)?.optInt("id",0)
                                        ?.takeIf { it>0 }
                            } else null
                            val panelFull=parent ?: (draft.optInt("panel_id",0)
                                .takeIf { it>0 } ?: (0x8000 or panelId))
                            edit {
                                if(!advanced)
                                    it.put("panel_id",panelFull).put("panel_name",panelName)
                                it.getJSONArray("zones").put(JSONObject()
                                    .put("id",zoneId).put("panel_id",panelFull)
                                    .put("name",label).put("pixels",0).put("role","unassigned"))
                            }
                            structureVersion++
                            // Firmware v2 cannot accept a zero-length Zone.
                            // Enter a real LED count before requesting preview.
                            layoutLiveEditPending.value=false
                            outputMessage.value="Section added locally; enter its LED count for live preview"
                            selectedZone=newSection
                            choosingZone=false
                            refresh()
                        }
                    }
                }
            }
            if(zones.length()>0) Pill("Remove zone",t) {
                pendingRemoveSection=selectedZone.coerceIn(0,zones.length()-1)
            }
            }
            val calibrated = draft.optJSONObject("calibration")
            val gamma = calibrated?.optBoolean("gamma_enabled", false) ?: false
            if(outputToolsOpen) Pill(if (gamma) "Gamma enabled ✓" else "Gamma disabled", t, gamma) {
                edit {
                    val cal = it.optJSONObject("calibration") ?: JSONObject()
                    cal.put("gamma_enabled", !gamma)
                    it.put("calibration", cal)
                }
            }
            if(outputToolsOpen) {
                Caption("Advanced output settings",t)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    BleConfigCodec.ORDERS.forEach { order ->
                        Pill(order,t,order==draft.optString("color_order")) {
                            edit { it.put("color_order",order) }
                        }
                    }
                }
                Pill("Reload from controller",t) {
                    if(ble.canReadPanelPreview()) ble.readPanelLaneSnapshot(index)
                    else outputMessage.value="Connect and authorize before reading controller settings"
                }
                // Destructive management is intentionally behind More, never
                // adjacent to the single everyday Save operation.
                Pill("Start Fresh",t,enabled=savingOutput.intValue<0 &&
                    ble.canReadPanelPreview() &&
                    ble.lastConfirmedPanelSnapshot(index)!=null) {
                    confirmingStartFresh=true
                }
            }
        }

    }
}
