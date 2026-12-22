package es.udc.gac.fastmpj.runtime;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankLogConfigTest
{
    @Test
    void theConfigurationFileOfTheUserIsUsedInsteadOfTheOneOfTheJdk()
    {
        assertEquals(Path.of("/etc/my-logging.properties"), RankLogConfig.baseConfiguration("/etc/my-logging.properties", "/opt/jdk"));
    }

    @Test
    void withoutAFileOfTheUserTheJdkOneIsUsed()
    {
        assertEquals(Path.of("/opt/jdk", "conf", "logging.properties"), RankLogConfig.baseConfiguration(null, "/opt/jdk"));
        assertEquals(Path.of("/opt/jdk", "conf", "logging.properties"), RankLogConfig.baseConfiguration(" ", "/opt/jdk"));
    }
}
