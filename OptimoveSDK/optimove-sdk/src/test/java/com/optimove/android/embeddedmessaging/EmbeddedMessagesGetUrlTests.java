package com.optimove.android.embeddedmessaging;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.TimeZone;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class EmbeddedMessagesGetUrlTests {

    private static final String BASE_URL =
            "https://optimobile-inbox-srv-test.example.net/api/v2/embedded-messages/get"
                    + "?tenantId=test-tenant-1&brandId=test-brand-1";
    private static final long NOW_MILLIS = 1_700_000_000_000L;
    // 2026-01-15T12:00:00Z (winter)
    private static final long JANUARY_MILLIS = 1_768_478_400_000L;
    // 2026-07-15T12:00:00Z (summer)
    private static final long JULY_MILLIS = 1_784_116_800_000L;

    private static String build(String timeZoneId, long nowMillis) {
        return OptimoveEmbeddedMessaging.buildGetUrl(
                BASE_URL, "user-1", TimeZone.getTimeZone(timeZoneId), nowMillis);
    }

    @Test
    public void ab_307506_sends_local_time_plus_60_for_utc_plus_1() {
        assertEquals(BASE_URL + "&customerId=user-1&LocalTime=60", build("GMT+01:00", NOW_MILLIS));
    }

    @Test
    public void ab_307506_sends_local_time_minus_300_for_utc_minus_5() {
        assertEquals(BASE_URL + "&customerId=user-1&LocalTime=-300", build("GMT-05:00", NOW_MILLIS));
    }

    @Test
    public void ab_307506_sends_local_time_0_for_utc() {
        assertEquals(BASE_URL + "&customerId=user-1&LocalTime=0", build("UTC", NOW_MILLIS));
    }

    @Test
    public void ab_307506_uses_standard_offset_in_winter() {
        assertEquals(BASE_URL + "&customerId=user-1&LocalTime=-300", build("America/New_York", JANUARY_MILLIS));
    }

    @Test
    public void ab_307506_uses_daylight_offset_in_summer() {
        assertEquals(BASE_URL + "&customerId=user-1&LocalTime=-240", build("America/New_York", JULY_MILLIS));
    }
}
