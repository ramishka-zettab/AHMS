package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** AHMS-144: a load that began before a change committed must not be kept. */
class SettingsServiceCacheTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SettingsService service = new SettingsService(jdbc);

    @Test
    void aLoadOvertakenByAChangeIsNotKept() {
        AtomicInteger loads = new AtomicInteger();
        doAnswer(call -> {
            int load = loads.incrementAndGet();
            ResultSet row = mock(ResultSet.class);
            when(row.getString("setting_key")).thenReturn("it.number");
            when(row.getString("value_type")).thenReturn("INTEGER");
            when(row.getString("value")).thenReturn(String.valueOf(load));
            if (load == 1) {
                service.dropCacheAfterCommit();   // another request commits while this one is still reading
            }
            call.<RowCallbackHandler>getArgument(1).processRow(row);
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class));

        assertThat(service.integer("it.number")).contains(1);
        assertThat(service.integer("it.number")).contains(2);
        assertThat(service.integer("it.number")).contains(2);
        verify(jdbc, times(2)).query(anyString(), any(RowCallbackHandler.class));
    }
}
