package ch.sbb.polarion.extension.docx_exporter.settings;

import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.appearance.AppearanceModel;
import ch.sbb.polarion.extension.generic.context.CurrentContextConfig;
import ch.sbb.polarion.extension.generic.context.CurrentContextExtension;
import ch.sbb.polarion.extension.generic.settings.SettingsService;
import com.polarion.platform.core.IPlatform;
import com.polarion.platform.core.PlatformContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

@ExtendWith({MockitoExtension.class, CurrentContextExtension.class})
@CurrentContextConfig("docx-exporter")
class AppearanceSettingsTest {

    @Test
    void featureNameIsAppearance() {
        assertThat(new AppearanceSettings(mock(SettingsService.class)).getFeatureName()).isEqualTo("appearance");
    }

    @Test
    void theConstructorPolarionUsesResolvesItsOwnSettingsService() {
        // The no-arg constructor is the one the extension is registered with: it takes no service and
        // looks one up on the platform instead, which a test only reaches with the platform stubbed.
        IPlatform platform = mock(IPlatform.class);
        try (MockedStatic<PlatformContext> platformContext = mockStatic(PlatformContext.class)) {
            platformContext.when(PlatformContext::getPlatform).thenReturn(platform);

            AppearanceSettings settings = new AppearanceSettings();

            assertThat(settings.getFeatureName()).isEqualTo("appearance");
            assertThat(settings.getSettingsService()).isNotNull();
        }
    }

    @Test
    void defaultValuesShowTheButton() {
        AppearanceModel defaults = new AppearanceSettings(mock(SettingsService.class)).defaultValues();
        assertThat(defaults.isLiveDocButton()).isTrue();
    }

    @Test
    void theFlagSurvivesSerialization() {
        AppearanceModel model = AppearanceModel.builder().liveDocButton(false).build();

        AppearanceModel read = new AppearanceModel();
        read.deserialize(model.serialize());

        assertThat(read.isLiveDocButton()).isFalse();
    }

    @Test
    void aSettingWithoutTheEntryKeepsTheButtonItHadBefore() {
        // A setting stored by an older version carries no entry. Reading it as "button off" would take the
        // button away from an installation which only upgraded.
        AppearanceModel read = new AppearanceModel();
        read.deserialize("-----BEGIN NAME-----\nDefault\n-----END NAME-----\n");

        assertThat(read.isLiveDocButton()).isTrue();
    }
}
