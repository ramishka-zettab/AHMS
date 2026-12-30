package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class UploadPolicyTest {

    @Test
    void thereIsNoRecoveryKeyWhenNoneIsSet() {
        SettingsService settings = mock(SettingsService.class);
        when(settings.integer(SettingKeys.OFFLINE_UPLOAD_WARNING)).thenReturn(Optional.of(4));
        when(settings.integer(SettingKeys.OFFLINE_ADMIN_ALERT)).thenReturn(Optional.of(24));

        assertThat(new UploadPolicyController(settings, new RecoveryKeys("", "", false)).policy())
            .isEqualTo(new UploadPolicyController.UploadPolicy(4, 24, null));
    }
}
