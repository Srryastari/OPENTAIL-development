package com.opentail.android;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShowSelectionGateTest {
    @Test public void reselectionAndDelayedPreviousRequest(){
        assertTrue(ShowSelectionGate.isCurrent(28,28));
        assertFalse(ShowSelectionGate.isCurrent(28,9));
        assertTrue(ShowSelectionGate.isCurrent(9,9));
        assertFalse(ShowSelectionGate.isCurrent(9,28));
        assertTrue(ShowSelectionGate.isCurrent(28,28));
        assertFalse(ShowSelectionGate.isCurrent(28,-1));
    }
    @Test public void auroraOtherPaletteUsesSameOrdinaryEffect(){
        assertTrue(ShowSelectionGate.thirdApplies(38,4));
        assertFalse(ShowSelectionGate.thirdApplies(38,0));
        assertFalse(ShowSelectionGate.thirdApplies(38,5));
        assertTrue(ShowSelectionGate.thirdApplies(95,0));
        assertFalse(ShowSelectionGate.thirdApplies(9,0));
        byte[] p=ContinuousFxCommand.encode(38,1,1,255,0,0,0,0,0,255,128,128,0);
        assertEquals(38,p[2]&255);assertEquals(10,p[1]&255);
    }
}
