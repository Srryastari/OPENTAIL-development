package com.opentail.android;

/** Keep delayed preview/Play tied to the authoritative current selection. */
final class ShowSelectionGate {
    static boolean isCurrent(int requested,int selected){
        return requested>=0&&requested==selected;
    }
    static boolean thirdApplies(int effect,int wirePalette){
        // Aurora consumes explicit third RGB only in the source-authentic
        // palette 4. Other palettes must play the SAME effect via opcode 10.
        return TertiaryFxCommand.supported(effect)&&(effect!=38||wirePalette==4);
    }
}
