package uk.ac.ebi.tsc.tesk.tes.service;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import uk.ac.ebi.tsc.tesk.tes.model.ServiceOrganization;
import uk.ac.ebi.tsc.tesk.tes.model.TesServiceInfo;

/**
 * @author aniewielska
 * @since 09/04/2021
 */
@ExtendWith(OutputCaptureExtension.class)
public class ServiceInfoServiceTest {

    /** A build without build info (e.g., classes run outside the jar) */
    private static final String NO_BUILD_VERSION = null;

    @TempDir public File folder;

    private Resource serviceInfoFile = new ClassPathResource("service-info.yaml");
    private ServiceInfoService subject = new ServiceInfoService(serviceInfoFile, NO_BUILD_VERSION);

    @Test
    public void getServiceInfo() throws URISyntaxException {
        subject.setUp();
        TesServiceInfo result = subject.getServiceInfo();
        TesServiceInfo expected =
                new TesServiceInfo()
                        .name("example application")
                        .createdAt(
                                LocalDateTime.parse("2001-12-14T21:59:00").atOffset(ZoneOffset.UTC))
                        .organization(
                                new ServiceOrganization().name("EBI").url("http://example.com"))
                        // TESK supports no backend parameters, also if the file doesn't say so
                        .tesResourcesBackendParameters(Collections.emptyList());
        assertThat(result, is(expected));
        subject.loadYaml();
        assertThat(result, is(expected));
    }

    /**
     * A file of a deployment may have the key of TES 1.1, but TESK supports no backend parameters:
     * service info lists none, whatever the file lists, and a warning says so (issue #145)
     */
    @Test
    public void getServiceInfo_backendParameters(CapturedOutput output) {
        ServiceInfoService service =
                new ServiceInfoService(
                        new ClassPathResource("service-info-backend-parameters.yaml"),
                        NO_BUILD_VERSION);
        service.setUp();
        TesServiceInfo result = service.getServiceInfo();
        assertThat(result.getName(), is("example application"));
        assertThat(result.getTesResourcesBackendParameters(), is(Collections.emptyList()));
        assertThat(output.getOut(), containsString("set it to []"));
    }

    /** The list of backend parameters counts for equality (issue #145) */
    @Test
    public void serviceInfo_backendParametersEquality() {
        TesServiceInfo info =
                new TesServiceInfo().tesResourcesBackendParameters(Collections.emptyList());
        TesServiceInfo same = new TesServiceInfo();
        same.setTesResourcesBackendParameters(Collections.emptyList());
        assertThat(info, is(same));
        assertThat(info.hashCode(), is(same.hashCode()));
        assertThat(info.toString(), containsString("tesResourcesBackendParameters: []"));
        assertThat(info, is(not(new TesServiceInfo())));
        assertThat(info, is(not(new TesServiceInfo().storage(Collections.emptyList()))));
    }

    /**
     * Without a version in the file, service info reports the version of the build, so that it
     * follows the running image also after an image-only upgrade (TESK#354)
     */
    @Test
    public void getServiceInfo_buildVersionWithoutVersionInFile() {
        ServiceInfoService service = new ServiceInfoService(serviceInfoFile, "9.8.7");
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is("9.8.7"));
    }

    /** An empty version in the file counts as none */
    @Test
    public void getServiceInfo_buildVersionWithEmptyVersionInFile() throws IOException {
        File file = new File(folder, "service-info.yaml");
        Files.write(file.toPath(), "name: first\nversion: ''\n".getBytes(StandardCharsets.UTF_8));
        ServiceInfoService service = new ServiceInfoService(new FileSystemResource(file), "9.8.7");
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is("9.8.7"));
    }

    /** A version in the file overrides the version of the build */
    @Test
    public void getServiceInfo_versionInFileOverridesBuildVersion() throws IOException {
        File file = new File(folder, "service-info.yaml");
        Files.write(
                file.toPath(),
                "name: first\nversion: 1.2.3-custom\n".getBytes(StandardCharsets.UTF_8));
        ServiceInfoService service = new ServiceInfoService(new FileSystemResource(file), "9.8.7");
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is("1.2.3-custom"));
    }

    /**
     * Without build info (e.g., classes run outside the jar), the version stays unset, and a
     * warning says so
     */
    @Test
    public void getServiceInfo_noVersionWithoutBuildInfo(CapturedOutput output) {
        ServiceInfoService service = new ServiceInfoService(serviceInfoFile, NO_BUILD_VERSION);
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is(nullValue()));
        assertThat(output.getOut(), containsString("no build info"));
    }

    /** Spring passes the build info of the jar, whose version service info then reports */
    @Test
    public void getServiceInfo_buildVersionFromBuildProperties() {
        Properties properties = new Properties();
        properties.setProperty("version", "9.8.7");
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("buildProperties", new BuildProperties(properties));
        ServiceInfoService service =
                new ServiceInfoService(
                        serviceInfoFile, beans.getBeanProvider(BuildProperties.class));
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is("9.8.7"));
    }

    /** Without build info, Spring passes none, and the version stays unset */
    @Test
    public void getServiceInfo_noBuildProperties() {
        ServiceInfoService service =
                new ServiceInfoService(
                        serviceInfoFile,
                        new StaticListableBeanFactory().getBeanProvider(BuildProperties.class));
        service.setUp();
        assertThat(service.getServiceInfo().getVersion(), is(nullValue()));
    }

    /** The version of the build is taken again on every reload, after a changed file too */
    @Test
    public void reload_keepsTheBuildVersion() throws IOException {
        File file = new File(folder, "service-info.yaml");
        Files.write(
                file.toPath(), "name: first\nversion: 1.0.0\n".getBytes(StandardCharsets.UTF_8));
        ServiceInfoService service = new ServiceInfoService(new FileSystemResource(file), "9.8.7");
        service.setUp();
        Files.write(file.toPath(), "name: second\n".getBytes(StandardCharsets.UTF_8));

        service.reload();

        assertThat(service.getServiceInfo().getVersion(), is("9.8.7"));
    }

    /** The file is read again periodically, so that changes need no restart */
    @Test
    public void reload_readsTheChangedFile() throws IOException {
        File file = new File(folder, "service-info.yaml");
        Files.write(file.toPath(), "name: first\n".getBytes(StandardCharsets.UTF_8));
        ServiceInfoService service =
                new ServiceInfoService(new FileSystemResource(file), NO_BUILD_VERSION);
        service.setUp();
        Files.write(file.toPath(), "name: second\n".getBytes(StandardCharsets.UTF_8));

        service.reload();

        assertThat(service.getServiceInfo().getName(), is("second"));
    }

    /** A file that can't be parsed is logged, and the service info read before is kept */
    @Test
    public void reload_keepsTheServiceInfoIfTheFileIsInvalid(CapturedOutput output)
            throws IOException {
        File file = new File(folder, "service-info.yaml");
        Files.write(file.toPath(), "name: first\n".getBytes(StandardCharsets.UTF_8));
        ServiceInfoService service =
                new ServiceInfoService(new FileSystemResource(file), NO_BUILD_VERSION);
        service.setUp();
        Files.write(file.toPath(), "name: [unclosed\n".getBytes(StandardCharsets.UTF_8));

        service.reload();

        assertThat(service.getServiceInfo().getName(), is("first"));
        assertThat(output.getOut(), containsString("Unable to parse Service Info Yaml"));
    }
}
