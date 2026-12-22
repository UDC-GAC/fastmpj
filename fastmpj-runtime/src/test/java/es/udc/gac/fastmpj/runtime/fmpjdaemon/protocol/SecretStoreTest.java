package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The secret: 32 random bytes in hexadecimal in a file that only its owner can read. */
class SecretStoreTest
{
    private static final String HEX = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    @TempDir
    Path tmp;

    private static boolean posix()
    {
        return FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    }

    private static String permissions(Path path) throws IOException
    {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    private Path secretWith(String content, String perms) throws IOException
    {
        Path file = tmp.resolve("secret-" + System.nanoTime());
        Files.writeString(file, content);

        if(posix())
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(perms));

        return file;
    }

    private static byte[] key()
    {
        byte[] key = new byte[Protocol.SECRET_LENGTH];

        for(int i = 0; i < key.length; i++)
            key[i] = (byte) Integer.parseInt(HEX.substring(2 * i, 2 * i + 2), 16);

        return key;
    }

    // ---- Creating it

    @Test
    void aMissingSecretIsCreatedWithRandomBytesInHexadecimalAndPermissionsOfItsOwner() throws IOException
    {
        Path file = tmp.resolve("secret");

        byte[] key = SecretStore.loadOrCreate(file);

        assertEquals(Protocol.SECRET_LENGTH, key.length);
        String text = Files.readString(file, StandardCharsets.US_ASCII);
        assertTrue(text.matches("[0-9a-f]{64}\n"), "the file holds 64 hexadecimal digits and a line feed: " + text);
        assertArrayEquals(key, SecretStore.load(file));

        if(posix())
            assertEquals("rw-------", permissions(file));
    }

    @Test
    void twoSecretsAreNotTheSame() throws IOException
    {
        assertFalse(java.util.Arrays.equals(SecretStore.loadOrCreate(tmp.resolve("a")), SecretStore.loadOrCreate(tmp.resolve("b"))));
    }

    @Test
    void anExistingSecretIsNotChanged() throws IOException
    {
        Path file = tmp.resolve("secret");
        byte[] first = SecretStore.loadOrCreate(file);
        String text = Files.readString(file);

        byte[] second = SecretStore.loadOrCreate(file);

        assertArrayEquals(first, second);
        assertEquals(text, Files.readString(file));
    }

    @Test
    void theDirectoryThatItNeedsIsCreatedForItsOwnerOnly() throws IOException
    {
        assumeTrue(posix());
        Path file = tmp.resolve("home").resolve(".fastmpj").resolve("secret");

        SecretStore.loadOrCreate(file);

        assertEquals("rwx------", permissions(file.getParent()), "the directory of the secret");
    }

    @Test
    void aDirectoryThatAlreadyExistsIsLeftAsItIs() throws IOException
    {
        assumeTrue(posix());
        Path dir = Files.createDirectory(tmp.resolve("shared"));
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));

        SecretStore.loadOrCreate(dir.resolve("secret"));

        assertEquals("rwxr-xr-x", permissions(dir));
    }

    @Test
    void creatingItLeavesNoTemporaryFileBehind() throws IOException
    {
        SecretStore.loadOrCreate(tmp.resolve("secret"));

        try(Stream<Path> files = Files.list(tmp))
        {
            assertEquals(List.of("secret"), files.map(p -> p.getFileName().toString()).collect(Collectors.toList()));
        }
    }

    @Test
    void manyProcessesThatCreateItAtTheSameTimeEndWithTheSameSecret() throws Exception
    {
        ExecutorService pool = Executors.newFixedThreadPool(8);

        try
        {
            for(int round = 0; round < 25; round++)
            {
                Path file = tmp.resolve("race-" + round);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<byte[]>> keys = new ArrayList<>();

                for(int i = 0; i < 8; i++)
                {
                    keys.add(pool.submit(() ->
                    {
                        start.await();
                        return SecretStore.loadOrCreate(file);
                    }));
                }

                start.countDown();
                byte[] expected = keys.get(0).get();

                for(Future<byte[]> key : keys)
                    assertArrayEquals(expected, key.get(), "round " + round + ": a process got another secret, or one that was half written");
            }
        }
        finally
        {
            pool.shutdownNow();
        }
    }

    // ---- Reading it

    @ParameterizedTest
    @ValueSource(strings = {HEX, HEX + "\n", HEX + "\r\n", "  " + HEX + "  \n", "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF\n"})
    void theSecretIsReadWhateverTheWhitespaceAndTheCaseOfTheDigits(String content) throws IOException
    {
        assertArrayEquals(key(), SecretStore.load(secretWith(content, "rw-------")));
    }

    @Test
    void everyReadGivesACopy() throws IOException
    {
        Path file = secretWith(HEX, "rw-------");

        byte[] first = SecretStore.load(file);
        first[0] = 99;

        assertNotSame(first, SecretStore.load(file));
        assertArrayEquals(key(), SecretStore.load(file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rw-------", "r--------", "rwx------"})
    void permissionsOfTheOwnerAloneAreAccepted(String permissions) throws IOException
    {
        assumeTrue(posix());

        assertArrayEquals(key(), SecretStore.load(secretWith(HEX, permissions)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rw-r-----", "rw----r--", "rw-r--r--", "rw-rw----", "rwxrwxrwx", "r--r-----"})
    void permissionsThatOthersCanUseAreRefusedWithTheCommandThatFixesThem(String perms) throws IOException
    {
        assumeTrue(posix());
        Path file = secretWith(HEX, perms);

        FMPJConfigException e = assertThrows(FMPJConfigException.class, () -> SecretStore.load(file));

        assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
        assertTrue(e.getMessage().contains("chmod 600"), e.getMessage());
        assertTrue(e.getMessage().contains(perms), "the message shows the permissions that it found: " + e.getMessage());
        assertEquals(3, e.exitCode());
    }

    @Test
    void theSecretIsNotCreatedWhenItIsRefusedForItsPermissions() throws IOException
    {
        assumeTrue(posix());
        Path file = secretWith(HEX, "rw-r--r--");

        assertThrows(FMPJConfigException.class, () -> SecretStore.loadOrCreate(file));

        assertEquals(HEX, Files.readString(file), "a secret that exists is never overwritten, not even to make it right");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "not a secret\n", "00112233", HEX + "00", "zz112233445566778899aabbccddeeff00112233445566778899aabbccddeeff", HEX + "\n" + HEX + "\n", "0x112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"})
    void aFileThatIsNotThirtyTwoBytesInHexadecimalIsRefusedAndNamed(String content) throws IOException
    {
        Path file = secretWith(content, "rw-------");

        FMPJConfigException e = assertThrows(FMPJConfigException.class, () -> SecretStore.load(file));

        assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
        assertTrue(e.getMessage().contains("secret") && e.getMessage().contains("64 hexadecimal digits"), e.getMessage());
        assertFalse(e.getMessage().contains(HEX), "the message must not show what was in the file");
    }

    @Test
    void aSecretThatDoesNotExistIsNotLoaded()
    {
        Path file = tmp.resolve("missing");

        FMPJConfigException e = assertThrows(FMPJConfigException.class, () -> SecretStore.load(file));

        assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
    }

    @Test
    void aDirectoryInPlaceOfTheSecretIsRefused() throws IOException
    {
        Path dir = Files.createDirectory(tmp.resolve("dir"));

        assertThrows(FMPJConfigException.class, () -> SecretStore.loadOrCreate(dir));
    }

    @Test
    void aLinkToASecretIsFollowedAndTheTargetIsTheOneThatIsChecked() throws IOException
    {
        assumeTrue(posix());
        Path real = secretWith(HEX, "rw-------");
        Path link = Files.createSymbolicLink(tmp.resolve("link"), real);

        assertArrayEquals(key(), SecretStore.load(link));

        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThrows(FMPJConfigException.class, () -> SecretStore.load(link));
    }

    @Test
    void aDirectoryWhereTheSecretCannotBeCreatedIsReportedWithItsName() throws IOException
    {
        assumeTrue(posix());
        assumeTrue(!"root".equals(System.getProperty("user.name")));
        Path dir = Files.createDirectory(tmp.resolve("readonly"));
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));

        try
        {
            FMPJConfigException e = assertThrows(FMPJConfigException.class, () -> SecretStore.loadOrCreate(dir.resolve("secret")));

            assertTrue(e.getMessage().contains(dir.toString()), e.getMessage());
        }
        finally
        {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void theDefaultSecretIsInTheHiddenDirectoryOfTheHomeOfTheUser()
    {
        assertEquals(Path.of(System.getProperty("user.home"), ".fastmpj", "secret"), SecretStore.defaultFile());
    }

    // ---- From the standard input (a daemon started with --secret-stdin)

    @ParameterizedTest
    @ValueSource(strings = {HEX, HEX + "\n", HEX + "\r\n", HEX + "\nanything that follows is not read\n"})
    void theSecretCanComeFromTheFirstLineOfAStream(String text) throws IOException
    {
        assertArrayEquals(key(), SecretStore.fromStandardInput(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "not a secret\n", "00112233\n"})
    void aStreamWithoutASecretIsRefusedWithTheWayToGiveIt(String text)
    {
        FMPJConfigException e = assertThrows(FMPJConfigException.class, () -> SecretStore.fromStandardInput(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))));

        assertTrue(e.getMessage().contains("standard input"), e.getMessage());
        assertTrue(e.getMessage().contains("64 hexadecimal digits"), e.getMessage());
    }

    @Test
    void aStreamWithoutLineEndingsIsNotReadForEver()
    {
        // A megabyte of digits and no line feed: the secret is a line of 64 digits, and what comes after is not waited for
        byte[] big = new byte[1 << 20];
        java.util.Arrays.fill(big, (byte) 'a');

        assertThrows(FMPJConfigException.class, () -> SecretStore.fromStandardInput(new ByteArrayInputStream(big)));
    }

    @Test
    void aSecretCanBeWrittenAsTheLineThatAStreamTakes() throws IOException
    {
        byte[] key = key();

        String line = SecretStore.toText(key);

        assertEquals(HEX, line);
        assertArrayEquals(key, SecretStore.fromStandardInput(new ByteArrayInputStream((line + "\n").getBytes(StandardCharsets.US_ASCII))));
        assertArrayEquals(key, SecretStore.load(secretWith(line, "rw-------")));
    }
}
