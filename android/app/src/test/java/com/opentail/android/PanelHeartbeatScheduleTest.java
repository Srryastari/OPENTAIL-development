package com.opentail.android;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class PanelHeartbeatScheduleTest {
    @Test public void blockedAttDoesNotSpendAnotherLanesDeadline() {
        GeometryTransactionManager.PanelHeartbeatSchedule schedule=new GeometryTransactionManager.PanelHeartbeatSchedule();
        List<Integer> sent=new ArrayList<>();
        schedule.pump(0,lane->{sent.add(lane);return true;});
        schedule.pump(100,lane->false);
        schedule.pump(200,lane->{sent.add(lane);return true;});
        schedule.pump(1400,lane->{fail("Not due");return true;});
        schedule.pump(1500,lane->{sent.add(lane);return true;});
        schedule.pump(1700,lane->{sent.add(lane);return true;});
        assertEquals(Arrays.asList(0,1,0,1),sent);
    }
}
