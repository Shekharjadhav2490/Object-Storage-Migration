package com.wcc.migration;
import com.wcc.migration.wcc.MigrationSettings;
import org.springframework.mock.env.MockEnvironment;
import org.junit.jupiter.api.Test;
import java.time.LocalTime;
import static org.junit.jupiter.api.Assertions.*;
class MigrationWindowTests {
    private MigrationSettings window(String from,String to){
        return new MigrationSettings(new MockEnvironment().withProperty("mig.window-start-utc",from).withProperty("mig.window-end-utc",to));
    }
    @Test void midnightWindow(){
        var s=window("22:00","05:00");
        assertTrue(s.windowOpenAt(LocalTime.of(22,0)));
        assertTrue(s.windowOpenAt(LocalTime.of(2,0)));
        assertFalse(s.windowOpenAt(LocalTime.of(5,0)));
        assertFalse(s.windowOpenAt(LocalTime.NOON));
    }
    @Test void normalWindow(){
        var s=window("06:00","08:00");
        assertTrue(s.windowOpenAt(LocalTime.of(6,0)));
        assertFalse(s.windowOpenAt(LocalTime.of(8,0)));
    }
    @Test void equalTimesInvalid(){assertThrows(IllegalArgumentException.class,()->window("08:00","08:00").windowOpen());}
}
