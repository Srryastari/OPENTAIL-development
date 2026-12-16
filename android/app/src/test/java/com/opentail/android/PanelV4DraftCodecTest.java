package com.opentail.android;

import org.junit.Test;
import org.json.JSONObject;
import org.json.JSONArray;
import static org.junit.Assert.*;

public class PanelV4DraftCodecTest {
    private static void put16(byte[] b,int at,int n){b[at]=(byte)n;b[at+1]=(byte)(n>>>8);}
    private static int u16(byte[] b,int at){return (b[at]&255)|((b[at+1]&255)<<8);}
    private static void name(byte[] b,int at,String s) {
        byte[] chars=s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(chars,0,b,at,chars.length);
    }
    private static PanelPreviewProtocol.LaneSnapshot snapshot(byte[] wire,int revision) {
        return snapshot(wire,revision,false,true);
    }
    private static PanelPreviewProtocol.LaneSnapshot snapshot(byte[] wire,int revision,
            boolean pending,boolean persistent) {
        byte[] header=new byte[14];
        header[0]=3;header[1]=(byte)0x81;header[2]=wire[1];
        put16(header,4,wire.length);put16(header,6,PanelPreviewProtocol.crc16(wire));
        put16(header,8,revision);put16(header,10,revision);
        header[12]=(byte)(pending?1:0);
        header[13]=(byte)(persistent?1:0);
        PanelPreviewProtocol.SnapshotHeader parsed=
            PanelPreviewProtocol.SnapshotHeader.parse(header,wire[1]&255);
        parsed.verify(wire,wire[1]&255);
        return new PanelPreviewProtocol.LaneSnapshot(parsed,wire);
    }
    @Test public void queuedSaveChecksTheDisplayedRevisionLaneAndEverySavedByte() throws Exception {
        for(int lane=0;lane<2;lane++) {
            byte[] original=PanelV4LayoutProtocol.expectedFactoryMap(lane);
            put16(original,2,137);
            PanelPreviewProtocol.LaneSnapshot displayed=snapshot(original,8);
            assertTrue(snapshot(original.clone(),8).sameSavedLayout(displayed));
            assertFalse(snapshot(original,9).sameSavedLayout(displayed));
            assertFalse(snapshot(PanelV4LayoutProtocol.expectedFactoryMap(1-lane),8)
                .sameSavedLayout(displayed));
            byte[] changed=original.clone();
            put16(changed,2,73);
            assertFalse(snapshot(changed,8).sameSavedLayout(displayed));
            assertFalse(displayed.sameSavedLayout(null));
            JSONObject draft=PanelV4DraftCodec.fromSnapshot(displayed).put("pixels",73);
            assertArrayEquals(changed,PanelV4DraftCodec.encode(lane,draft,displayed));
        }
    }

    @Test public void explicitZeroClearsPhysicalGeometryWithoutMutatingTheDraft() throws Exception {
        byte[] factory=PanelV4LayoutProtocol.expectedFactoryMap(1);
        PanelPreviewProtocol.LaneSnapshot confirmed=snapshot(factory,7);
        JSONObject draft=PanelV4DraftCodec.fromSnapshot(confirmed)
            .put("name","Right custom").put("pixels",137).put("v4_advanced",true)
            .put("panel_id",0x8002).put("panel_name","Right panel");
        draft.getJSONArray("zones").put(new JSONObject().put("pixels",137));
        JSONObject cleared=PanelV4DraftCodec.zeroDraft(draft);
        assertEquals(137,draft.getInt("pixels"));
        assertEquals(1,draft.getJSONArray("zones").length());
        assertEquals("Right custom",cleared.getString("name"));
        assertFalse(cleared.has("panel_id"));
        byte[] wire=PanelV4DraftCodec.encode(1,cleared,confirmed);
        assertEquals(1,wire[1]);
        assertEquals(0,u16(wire,2));
        assertEquals(0,wire[37]);
        assertEquals(0,wire[38]);
    }

    @Test public void factoryZeroMapNeedsNoSyntheticPlaceholder() throws Exception {
        for(int lane=0;lane<2;lane++) {
            byte[] before=PanelV4LayoutProtocol.expectedFactoryMap(lane);
            JSONObject draft=PanelV4DraftCodec.fromSnapshot(snapshot(before,1));
            assertEquals(0,draft.getInt("pixels"));
            assertEquals(0,draft.getJSONArray("zones").length());
            assertEquals("Pixel OUT "+(lane+1),draft.getString("name"));
            assertTrue(draft.getBoolean("v4_editable"));
            assertArrayEquals(before,PanelV4DraftCodec.encode(lane,draft,snapshot(before,1)));
        }
    }
    @Test public void selectorDistinguishesUnreadFromConfirmedZeroAndForty() throws Exception {
        for(int lane=0;lane<2;lane++) {
            String prefix="O"+(lane+1)+" · ";
            byte[] wire=PanelV4LayoutProtocol.expectedFactoryMap(lane);
            assertEquals(prefix+"Saved count unknown",PanelV4DraftCodec.savedSelectorLabel(lane,null));
            assertEquals(prefix+"0 saved LEDs",PanelV4DraftCodec.savedSelectorLabel(lane,
                PanelV4DraftCodec.fromSnapshot(snapshot(wire,7))));
            put16(wire,2,40);
            assertEquals(prefix+"40 saved LEDs",PanelV4DraftCodec.savedSelectorLabel(lane,
                PanelV4DraftCodec.fromSnapshot(snapshot(wire,8))));
        }
    }

    @Test public void savedCountsRequireDurableReadbackForThatOutput() throws Exception {
        for(int lane=0;lane<2;lane++) {
            byte[] wire=PanelV4LayoutProtocol.expectedFactoryMap(lane);
            put16(wire,2,100);
            PanelPreviewProtocol.LaneSnapshot proposed=snapshot(wire,2,true,true);
            PanelPreviewProtocol.LaneSnapshot saved=snapshot(wire,2);
            assertNull(PanelV4DraftCodec.savedLayoutAfterRead(proposed,null));
            assertSame(saved,PanelV4DraftCodec.savedLayoutAfterRead(saved,null));
            assertEquals(100,PanelV4DraftCodec.savedSelectorPixels(PanelV4DraftCodec.fromSnapshot(saved)));
            put16(wire,2,0);
            assertSame(saved,PanelV4DraftCodec.savedLayoutAfterRead(snapshot(wire,3,true,true),saved));
            PanelPreviewProtocol.LaneSnapshot zero=snapshot(wire,3);
            assertSame(zero,PanelV4DraftCodec.savedLayoutAfterRead(zero,saved));
            assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(PanelV4DraftCodec.fromSnapshot(zero)));
            assertNull(PanelV4DraftCodec.savedLayoutAfterRead(snapshot(wire,3,false,false),saved));
            assertNull(PanelV4DraftCodec.savedLayoutAfterRead(proposed,snapshot(
                PanelV4LayoutProtocol.expectedFactoryMap(1-lane),2)));
            assertNull(PanelV4DraftCodec.savedLayoutAfterRead(null,saved));
        }
    }
    @Test public void outputSelectorTracksOnlySavedPanelV4NotUnsavedDraftOrRmtBudget() throws Exception {
        PanelPreviewProtocol.LaneSnapshot leftZero=snapshot(
            PanelV4LayoutProtocol.expectedFactoryMap(0),1);
        PanelPreviewProtocol.LaneSnapshot rightZero=snapshot(
            PanelV4LayoutProtocol.expectedFactoryMap(1),1);
        JSONObject savedLeft=PanelV4DraftCodec.fromSnapshot(leftZero);
        JSONObject savedRight=PanelV4DraftCodec.fromSnapshot(rightZero);
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(null)); // not loaded
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(savedLeft));
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(savedRight));
        assertEquals(0,savedRight.getJSONArray("zones").length());

        // Editing O2 is independent from its saved count and O1.
        JSONObject unsavedRight=new JSONObject(savedRight.toString());
        unsavedRight.put("pixels",522);
        assertEquals(522,unsavedRight.getInt("pixels"));
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(savedRight));
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(savedLeft));

        JSONObject rightDraft=new JSONObject(savedRight.toString());
        rightDraft.put("pixels",80);
        rightDraft.getJSONArray("zones").put(new JSONObject()
            .put("name","Right").put("pixels",80).put("role","unassigned"));
        byte[] rightWire=PanelV4DraftCodec.encode(1,rightDraft,rightZero);
        JSONObject confirmedRight=PanelV4DraftCodec.fromSnapshot(snapshot(rightWire,2));
        assertEquals(80,PanelV4DraftCodec.savedSelectorPixels(confirmedRight));
        assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(savedLeft));

        // When a verified O2 snapshot really stores 522, show 522. No reset.
        rightDraft.put("pixels",522);
        rightDraft.getJSONArray("zones").getJSONObject(0).put("pixels",522);
        byte[] longWire=PanelV4DraftCodec.encode(1,rightDraft,rightZero);
        JSONObject actuallySaved=PanelV4DraftCodec.fromSnapshot(snapshot(longWire,3));
        assertEquals(522,PanelV4DraftCodec.savedSelectorPixels(actuallySaved));
    }

    @Test public void lostSaveConfirmationAndFreshAppReadOnlyPersistedCounts() throws Exception {
        java.util.Random random=new java.util.Random(127111L);
        for(int lane=0;lane<2;lane++)for(int trial=0;trial<17;trial++){
            int pixels=trial==0?100:1+random.nextInt(PanelV4DraftCodec.MAX_LEDS);
            PanelPreviewProtocol.LaneSnapshot zero=snapshot(
                PanelV4LayoutProtocol.expectedFactoryMap(lane),7);
            JSONObject draft=PanelV4DraftCodec.fromSnapshot(zero).put("pixels",pixels);
            draft.getJSONArray("zones").put(new JSONObject()
                .put("name","Zone").put("pixels",pixels).put("role","unassigned"));
            byte[] candidate=PanelV4DraftCodec.encode(lane,draft,zero);
            assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(PanelV4DraftCodec.fromSnapshot(zero)));
            // Simulated clean app: no draft, no Save receipt, only controller bytes.
            assertEquals(0,PanelV4DraftCodec.savedSelectorPixels(PanelV4DraftCodec.fromSnapshot(
                snapshot(zero.wire,7))));
            PanelV4DraftCodec.SaveReceipt receipt=new PanelV4DraftCodec.SaveReceipt("controller-A",lane,zero,candidate);
            assertFalse(receipt.matches("controller-A",zero));
            assertFalse(receipt.matches("controller-A",snapshot(candidate,8,true,true)));
            assertFalse(receipt.matches("controller-A",snapshot(candidate,8,false,false)));
            assertFalse(receipt.matches("controller-A",snapshot(candidate,7)));
            assertFalse(receipt.matches("controller-A",snapshot(candidate,9)));
            assertFalse(receipt.matches("controller-B",snapshot(candidate,8)));
            assertFalse(receipt.matches("controller-A",snapshot(
                PanelV4LayoutProtocol.expectedFactoryMap(1-lane),8)));
            PanelPreviewProtocol.LaneSnapshot committed=snapshot(candidate,8);
            assertTrue(receipt.matches("controller-A",committed));
            assertEquals(pixels,PanelV4DraftCodec.savedSelectorPixels(
                PanelV4DraftCodec.fromSnapshot(PanelV4DraftCodec.savedLayoutAfterRead(committed,null))));
            byte[] changed=candidate.clone();put16(changed,2,pixels==1?2:1);
            assertFalse(receipt.matches("controller-A",snapshot(changed,8)));
        }
    }

    @Test public void firstRealZoneRetainsFull16BitIdentityAfterReadback() throws Exception {
        byte[] empty=PanelV4LayoutProtocol.expectedFactoryMap(0);
        PanelPreviewProtocol.LaneSnapshot first=snapshot(empty,4);
        JSONObject draft=PanelV4DraftCodec.fromSnapshot(first);
        draft.put("pixels",100);
        draft.getJSONArray("zones").put(new JSONObject().put("pixels",100)
            .put("name","Brake").put("role","brake"));
        byte[] wire=PanelV4DraftCodec.encode(0,draft,first);
        assertEquals(100,(wire[2]&255)|((wire[3]&255)<<8));
        assertEquals(1,wire[37]&255);assertEquals(1,wire[38]&255);
        assertEquals(0x8001,(wire[39]&255)|((wire[40]&255)<<8));
        assertEquals(0x4081,(wire[155]&255)|((wire[156]&255)<<8));
        assertEquals(3,wire[184]&255); // BRAKE role
        JSONObject confirmed=PanelV4DraftCodec.fromSnapshot(snapshot(wire,5));
        assertEquals(0x4081,confirmed.getJSONArray("zones").getJSONObject(0).getInt("id"));
        assertArrayEquals(wire,PanelV4DraftCodec.encode(0,confirmed,snapshot(wire,5)));
    }
    @Test public void freshO2PreviewAndDurableSaveShareTheSameFullIds() throws Exception {
        byte[] zero=PanelV4LayoutProtocol.expectedFactoryMap(1);
        PanelPreviewProtocol.LaneSnapshot first=snapshot(zero,2);
        JSONObject draft=PanelV4DraftCodec.fromSnapshot(first);
        draft.put("pixels",80);
        draft.getJSONArray("zones").put(new JSONObject()
            .put("name","Right").put("pixels",80).put("role","unassigned"));
        byte[] wire=PanelV4DraftCodec.encode(1,draft,first);
        assertEquals(0x8002,(wire[39]&255)|((wire[40]&255)<<8));
        assertEquals(0x4089,(wire[155]&255)|((wire[156]&255)<<8));
        assertEquals(255,wire[184]&255);
    }

    @Test public void metadataOnlySavePreservesAcceptedPhysicalGeometry() throws Exception {
        byte[] zero=PanelV4LayoutProtocol.expectedFactoryMap(0);
        PanelPreviewProtocol.LaneSnapshot first=snapshot(zero,3);
        JSONObject base=PanelV4DraftCodec.fromSnapshot(first);
        base.put("pixels",100).put("panel_id",0x8001)
            .put("panel_name","Panel O1");
        base.getJSONArray("zones").put(new JSONObject()
            .put("id",0x4081).put("panel_id",0x8001)
            .put("name","Tail").put("pixels",100).put("role","unassigned"));
        byte[] accepted=PanelV4DraftCodec.encode(0,base,first);
        JSONObject metadata=new JSONObject(base.toString())
            .put("name","Custom Left").put("panel_name","Main Tail")
            .put("color_order","RGB");
        metadata.getJSONArray("zones").getJSONObject(0).put("name","Light A");
        JSONObject calibration=metadata.getJSONObject("calibration");
        calibration.getJSONArray("rgb_gain").put(0,123);
        calibration.getJSONArray("white_gain").put(1,177);
        calibration.put("gamma_enabled",true);
        byte[] candidate=PanelV4DraftCodec.encode(0,metadata,first);
        assertFalse(java.util.Arrays.equals(accepted,candidate));
        assertEquals(100,(candidate[2]&255)|((candidate[3]&255)<<8));
        assertEquals(0x8001,(candidate[39]&255)|((candidate[40]&255)<<8));
        assertEquals(0x4081,(candidate[155]&255)|((candidate[156]&255)<<8));
        assertEquals(0,((candidate[187]&255)|((candidate[188]&255)<<8)));
        assertEquals(100,((candidate[189]&255)|((candidate[190]&255)<<8)));
        assertEquals(255,candidate[184]&255);
        assertEquals(123,candidate[30]&255);
        assertEquals(177,candidate[34]&255);
        assertEquals(1,candidate[36]&255);
        assertEquals(0,candidate[4]&255);
        JSONObject readback=PanelV4DraftCodec.fromSnapshot(snapshot(candidate,4));
        assertEquals("Custom Left",readback.getString("name"));
        assertEquals("Main Tail",readback.getString("panel_name"));
        assertEquals("Light A",
            readback.getJSONArray("zones").getJSONObject(0).getString("name"));
        assertArrayEquals(candidate,
            PanelV4DraftCodec.encode(0,readback,snapshot(candidate,4)));
    }

    @Test public void independentUnsavedOutputCandidatesPreserveOffRoleAndNeverCrossLanes() throws Exception {
        byte[] baselineO1=PanelV4LayoutProtocol.expectedFactoryMap(0);
        byte[] baselineO2=PanelV4LayoutProtocol.expectedFactoryMap(1);
        JSONObject left=PanelV4DraftCodec.fromSnapshot(snapshot(baselineO1,7));
        JSONObject right=PanelV4DraftCodec.fromSnapshot(snapshot(baselineO2,9));
        left.put("pixels",100).put("panel_id",0x8001).put("panel_name","Panel O1");
        right.put("pixels",80).put("panel_id",0x8002).put("panel_name","Panel O2");
        left.getJSONArray("zones").put(new JSONObject()
            .put("id",0x4081).put("panel_id",0x8001).put("name","Left")
            .put("pixels",100).put("role","unassigned"));
        right.getJSONArray("zones").put(new JSONObject()
            .put("id",0x4089).put("panel_id",0x8002).put("name","Right")
            .put("pixels",80).put("role","unassigned"));
        byte[] one=PanelV4DraftCodec.encode(0,left,snapshot(baselineO1,7));
        byte[] two=PanelV4DraftCodec.encode(1,right,snapshot(baselineO2,9));
        assertEquals(0,one[1]&255);assertEquals(1,two[1]&255);
        assertEquals(100,(one[2]&255)|((one[3]&255)<<8));
        assertEquals(80,(two[2]&255)|((two[3]&255)<<8));
        assertEquals(0x8001,(one[39]&255)|((one[40]&255)<<8));
        assertEquals(0x8002,(two[39]&255)|((two[40]&255)<<8));
        assertEquals(0x4081,(one[155]&255)|((one[156]&255)<<8));
        assertEquals(0x4089,(two[155]&255)|((two[156]&255)<<8));
        assertEquals(255,one[184]&255);assertEquals(255,two[184]&255);
        assertArrayEquals(baselineO1,PanelV4LayoutProtocol.expectedFactoryMap(0));
        assertArrayEquals(baselineO2,PanelV4LayoutProtocol.expectedFactoryMap(1));
        assertFalse(java.util.Arrays.equals(one,two));
        assertNotEquals(PanelPreviewProtocol.crc16(one),PanelPreviewProtocol.crc16(two));
        try {
            PanelV4DraftCodec.encode(0,left,snapshot(baselineO2,9));
            fail("cross-lane confirmation");
        }catch(IllegalArgumentException expected){}
    }

    @Test public void rejectsComplexGeometryRatherThanFlatteningItsRanges() throws Exception {
        byte[] wire=PanelV4LayoutProtocol.expectedFactoryMap(0);
        put16(wire,2,100);wire[37]=1;wire[38]=1;
        put16(wire,39,0x8001);name(wire,42,"Panel 1");wire[67]=1;
        put16(wire,155,0x4001);put16(wire,157,0x8001);
        name(wire,159,"Brake");wire[184]=3;wire[186]=2;
        put16(wire,187,0);put16(wire,189,50);
        put16(wire,191,60);put16(wire,193,40);
        PanelPreviewProtocol.LaneSnapshot confirmed=snapshot(wire,12);
        JSONObject draft=PanelV4DraftCodec.fromSnapshot(confirmed);
        assertTrue(draft.getBoolean("v4_editable"));
        assertTrue(draft.getBoolean("v4_advanced"));
        assertEquals(2,draft.getJSONArray("zones").getJSONObject(0)
            .getJSONArray("ranges").length());
        assertArrayEquals("Accepted two-range geometry must roundtrip unchanged",
            wire,PanelV4DraftCodec.encode(0,draft,confirmed));
        JSONObject renamed=new JSONObject(draft.toString());
        renamed.getJSONArray("zones").getJSONObject(0).put("name","Left Tail");
        byte[] metadata=PanelV4DraftCodec.encode(0,renamed,confirmed);
        assertEquals(0,u16(metadata,187));assertEquals(50,u16(metadata,189));
        assertEquals(60,u16(metadata,191));assertEquals(40,u16(metadata,193));
    }
}
