package uk.ac.ebi.tsc.tesk.tes.service;

import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.TypeDescription;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Construct;
import org.yaml.snakeyaml.constructor.Constructor;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeId;
import org.yaml.snakeyaml.nodes.Tag;
import uk.ac.ebi.tsc.tesk.tes.model.TesServiceInfo;

/**
 * @author aniewielska
 * @since 03/06/2020
 */
@Service
@Slf4j
public class ServiceInfoService {

    private static final int RELOAD_INTERVAL = 1000 * 60 * 60;

    private TesServiceInfo serviceInfo;

    private final Resource resourceFile;

    /** The version of the build (`project.version`), or null without build info */
    private final String buildVersion;

    /**
     * Reads the service info from the file, and reports the version of the build if the file sets
     * none
     *
     * @param resourceFile the YAML file of the service info
     * @param buildProperties the build info of the jar (`META-INF/build-info.properties`), if any
     */
    @Autowired
    public ServiceInfoService(
            @Value("${tesk.api.service-info.location}") Resource resourceFile,
            ObjectProvider<BuildProperties> buildProperties) {
        this(
                resourceFile,
                Optional.ofNullable(buildProperties.getIfAvailable())
                        .map(BuildProperties::getVersion)
                        .orElse(null));
    }

    /**
     * @param resourceFile the YAML file of the service info
     * @param buildVersion the version that service info reports if the file sets none, or null
     */
    public ServiceInfoService(Resource resourceFile, String buildVersion) {
        this.resourceFile = resourceFile;
        this.buildVersion = buildVersion;
    }

    @PostConstruct
    public void setUp() {
        loadYaml();
    }

    @Scheduled(fixedDelay = RELOAD_INTERVAL, initialDelay = RELOAD_INTERVAL)
    public void reload() {
        log.debug("Reload Service Info Yaml");
        loadYaml();
    }

    public void loadYaml() {
        Yaml yaml = new Yaml(new OffsetDateTimePropertyConstructor());
        try (InputStream is = resourceFile.getInputStream()) {
            TesServiceInfo loaded = yaml.loadAs(is, TesServiceInfo.class);
            List<String> backendParameters = loaded.getTesResourcesBackendParameters();
            if (backendParameters != null && !backendParameters.isEmpty()) {
                log.warn(
                        "Service info lists tesResources_backend_parameters, but TESK supports"
                                + " none and ignores them in tasks: it reports none; set it to []");
            }
            // TESK supports no backend parameters, whatever the file lists (TES 1.1)
            loaded.setTesResourcesBackendParameters(Collections.emptyList());
            // The running build is the source of truth for the version, unless the file sets one
            // (e.g., after an upgrade of only the image, TESK#354)
            if (loaded.getVersion() == null || loaded.getVersion().isBlank()) {
                loaded.setVersion(buildVersion);
                if (buildVersion == null) {
                    log.warn(
                            "Service info sets no version, and there is no build info to take it"
                                    + " from: it reports none; set version in the file");
                }
            }
            serviceInfo = loaded;
        } catch (Exception e) {
            log.error("Unable to parse Service Info Yaml", e);
        }
    }

    public TesServiceInfo getServiceInfo() {
        return serviceInfo;
    }

    // https://bitbucket.org/asomov/snakeyaml/wiki/Howto#markdown-header-how-to-parse-jodatime
    class OffsetDateTimePropertyConstructor extends Constructor {
        public OffsetDateTimePropertyConstructor() {
            // SnakeYAML 2 has no constructor without options; these are its defaults
            super(new LoaderOptions());
            yamlClassConstructors.put(NodeId.scalar, new TimeStampConstruct());
            // keys of the service info schema that aren't Java property names (TES 1.1)
            TypeDescription serviceInfo = new TypeDescription(TesServiceInfo.class);
            serviceInfo.substituteProperty(
                    "tesResources_backend_parameters",
                    List.class,
                    "getTesResourcesBackendParameters",
                    "setTesResourcesBackendParameters",
                    String.class);
            addTypeDescription(serviceInfo);
        }

        class TimeStampConstruct extends Constructor.ConstructScalar {
            @Override
            public Object construct(Node nnode) {
                // a change here - Tag != String
                if (nnode.getTag().toString().equals("tag:yaml.org,2002:timestamp")) {
                    Construct dateConstructor = yamlConstructors.get(Tag.TIMESTAMP);
                    Date date = (Date) dateConstructor.construct(nnode);
                    return date.toInstant().atOffset(ZoneOffset.UTC);
                } else {
                    return super.construct(nnode);
                }
            }
        }
    }
}
