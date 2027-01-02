package uk.ac.ebi.tsc.tesk;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.ac.ebi.tsc.tesk.UrlConstants.API_DOCS_URL;

import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.util.Config;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code X-Forwarded-*} headers of a client that is no trusted proxy (not in {@code
 * server.tomcat.remoteip.internal-proxies}) are ignored: the server URL in the API description and
 * the scheme of the request stay those of the connection. With a server, as in {@link
 * ForwardedHeadersIT}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(
        locations = {"classpath:application.properties"},
        properties = {
            TestIssuer.ISSUER_URL,
            TestIssuer.AUDIENCES,
            TestIssuer.DECISION_SERVICE,
            "spring.profiles.active=auth",
            // Without the loopback addresses, from which the test connects
            "server.tomcat.remoteip.internal-proxies=10.0.0.0/8"
        })
public class ForwardedHeadersUntrustedIT {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @LocalServerPort private int port;

    @TestConfiguration
    static class KubernetesClientMock {
        @Bean
        @Primary
        public ApiClient kubernetesApiClient() {
            return Config.fromUrl("http://localhost:9000", false);
        }
    }

    @Test
    public void forwardedHeaders_ofUntrustedClient_areIgnored() throws Exception {
        HttpResponse<String> description =
                CLIENT.send(
                        HttpRequest.newBuilder(
                                        URI.create("http://localhost:" + port + API_DOCS_URL))
                                .header("X-Forwarded-Host", "tesk.example.org")
                                .header("X-Forwarded-Proto", "https")
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        assertThat(description.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(description.body()).path("servers").path(0).path("url").asString())
                .isEqualTo("http://localhost:" + port);
        assertThat(description.headers().firstValue("Strict-Transport-Security")).isEmpty();
    }
}
