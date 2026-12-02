package uk.ac.ebi.tsc.tesk;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.ac.ebi.tsc.tesk.UrlConstants.SERVICE_INFO_URL;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Without authentication there is no token to check, so the setting that requires a token has no
 * effect
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
        locations = {"classpath:application.properties"},
        properties = {"spring.profiles.active=noauth", "tesk.api.service-info.public=false"})
public class ServiceInfoNoAuthIT {

    @Autowired private MockMvc mvc;

    @Autowired private BuildProperties buildProperties;

    @Test
    public void withoutToken_isOk() throws Exception {
        this.mvc.perform(get(SERVICE_INFO_URL)).andExpect(status().isOk());
    }

    /**
     * The built-in service info sets no version, so it reports the version of the build, which
     * follows the running image also after an image-only upgrade (TESK#354)
     */
    @Test
    public void version_isTheBuildVersion() throws Exception {
        assertThat(buildProperties.getVersion(), is(not(emptyOrNullString())));
        this.mvc
                .perform(get(SERVICE_INFO_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(buildProperties.getVersion()));
    }
}
