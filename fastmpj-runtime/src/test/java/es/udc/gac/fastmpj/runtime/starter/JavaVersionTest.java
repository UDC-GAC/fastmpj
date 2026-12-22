package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The version of the JVM that a command is going to start, read from the file {@code release} of its JDK: starting
 * {@code java -version} to ask would cost more than the rest of starting a rank.
 */
class JavaVersionTest
{
    @TempDir
    Path tmp;

    private Path jdk(String name, String release) throws IOException
    {
        Path home = Files.createDirectories(tmp.resolve(name));
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("bin").resolve("java"), "#!/bin/sh\n");
        home.resolve("bin").resolve("java").toFile().setExecutable(true);

        if(release != null)
            Files.writeString(home.resolve("release"), release);

        return home;
    }

    @ParameterizedTest
    @CsvSource({"25, 25", "25.0.1, 25", "24-ea, 24", "24.0.1+9, 24", "21.0.2, 21", "17.0.1+12, 17", "11, 11", "11.0.22, 11", "1.8.0_302, 8", "1.7.0, 7", "9.0.4, 9"})
    void theMajorVersionIsTheOneThatTheJavaVersionStringNames(String version, int major)
    {
        assertEquals(major, JavaVersion.parseMajor(version));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "abc", "x.1", "-", "1.", "1.x.0"})
    void aVersionThatIsNotOneIsUnknown(String version)
    {
        assertEquals(-1, JavaVersion.parseMajor(version));
    }

    @Test
    void theVersionOfAJdkIsInItsReleaseFile() throws IOException
    {
        Path home = jdk("jdk-24", "IMPLEMENTOR=\"Eclipse Adoptium\"\nJAVA_VERSION=\"24.0.1\"\nJAVA_VERSION_DATE=\"2025-04-15\"\nOS_NAME=\"Linux\"\n");

        assertEquals(24, JavaVersion.major(home.resolve("bin").resolve("java").toString(), ""));
    }

    @Test
    void aJdkWithoutAReleaseFileOrWithoutAVersionInItIsUnknown() throws IOException
    {
        assertEquals(-1, JavaVersion.major(jdk("none", null).resolve("bin").resolve("java").toString(), ""));
        assertEquals(-1, JavaVersion.major(jdk("empty", "").resolve("bin").resolve("java").toString(), ""));
        assertEquals(-1, JavaVersion.major(jdk("other", "IMPLEMENTOR=\"x\"\n").resolve("bin").resolve("java").toString(), ""));
        assertEquals(-1, JavaVersion.major(jdk("junk", "JAVA_VERSION=\"not a version\"\n").resolve("bin").resolve("java").toString(), ""));
    }

    @Test
    void aJavaThatDoesNotExistIsUnknown()
    {
        assertEquals(-1, JavaVersion.major(tmp.resolve("nowhere").resolve("bin").resolve("java").toString(), ""));
        assertEquals(-1, JavaVersion.major("java", tmp.resolve("empty-dir").toString()));
    }

    @Test
    void aJavaThatIsOnlyANameIsLookedForInThePathInOrder() throws IOException
    {
        Path first = jdk("first", "JAVA_VERSION=\"21.0.2\"\n");
        Path second = jdk("second", "JAVA_VERSION=\"25\"\n");
        String path = tmp.resolve("not-there") + File.pathSeparator + first.resolve("bin") + File.pathSeparator + second.resolve("bin");

        assertEquals(21, JavaVersion.major("java", path));
    }

    @Test
    void aLinkToTheJavaOfAJdkIsFollowedToItsHome() throws IOException
    {
        assumeTrue(File.separatorChar == '/');
        Path home = jdk("real-jdk", "JAVA_VERSION=\"25\"\n");
        Path links = Files.createDirectories(tmp.resolve("usr-bin"));
        Files.createSymbolicLink(links.resolve("java"), home.resolve("bin").resolve("java"));

        // /usr/bin/java is usually a link, maybe of several steps, to a JDK that is somewhere else
        assertEquals(25, JavaVersion.major("java", links.toString()));
        assertEquals(25, JavaVersion.major(links.resolve("java").toString(), ""));
    }

    @Test
    void aFileOfThePathThatIsNotExecutableIsNotTheJava() throws IOException
    {
        assumeTrue(File.separatorChar == '/');
        Path home = jdk("no-exec", "JAVA_VERSION=\"25\"\n");
        Files.setPosixFilePermissions(home.resolve("bin").resolve("java"), PosixFilePermissions.fromString("rw-r--r--"));

        assertEquals(-1, JavaVersion.major("java", home.resolve("bin").toString()));
    }
}
