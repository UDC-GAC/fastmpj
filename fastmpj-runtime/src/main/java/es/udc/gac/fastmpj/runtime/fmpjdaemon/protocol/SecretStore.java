package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Set;

import es.udc.gac.fastmpj.runtime.FMPJConfigException;

/**
 * The secret that daemons and clients share: 32 random bytes written as 64 hexadecimal digits in a file that only its owner
 * can read, by default {@code ~/.fastmpj/secret}. Whoever needs it first creates it, so a user with one machine or with a
 * home directory shared by the nodes does nothing. A secret that exists is never rewritten, and one that others could read
 * is refused: it is not a secret any more. The error messages say what to do, and never show what the file held.
 */
public final class SecretStore
{
    private static final int DIGITS = 2 * Protocol.SECRET_LENGTH;
    private static final int MAX_LINE = 1024;
    private static final Set<PosixFilePermission> OTHERS = Set.of(PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE,
            PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);

    private SecretStore()
    {}

    /** {@code ~/.fastmpj/secret}. */
    public static Path defaultFile()
    {
        return Path.of(System.getProperty("user.home"), ".fastmpj", "secret");
    }

    /** The secret of the file, which is created, with the directory that it needs, if there is none. */
    public static byte[] loadOrCreate(Path file)
    {
        if(!Files.exists(file))
            create(file);

        return load(file);
    }

    /** The secret of the file. */
    public static byte[] load(Path file)
    {
        if(!Files.exists(file))
            throw new FMPJConfigException("The secret file " + file + " does not exist");

        if(!Files.isRegularFile(file))
            throw new FMPJConfigException("The secret file " + file + " is not a regular file");

        checkPermissions(file);

        try
        {
            return decode(Files.readString(file, StandardCharsets.US_ASCII).strip(), "The secret file " + file);
        }
        catch(IOException e)
        {
            throw new FMPJConfigException("Cannot read the secret file " + file + ": " + e, e);
        }
    }

    /** The secret that a daemon is given in the first line of its standard input, so that it is never in a command line. */
    public static byte[] fromStandardInput(InputStream in)
    {
        ByteArrayOutputStream line = new ByteArrayOutputStream();

        try
        {
            int c;

            while((c = in.read()) >= 0 && c != '\n' && line.size() <= MAX_LINE)
                line.write(c);
        }
        catch(IOException e)
        {
            throw new FMPJConfigException("Cannot read the secret from the standard input: " + e, e);
        }

        return decode(new String(line.toByteArray(), StandardCharsets.US_ASCII).strip(), "The first line of the standard input");
    }

    private static void create(Path file)
    {
        Path dir = file.toAbsolutePath().getParent();
        Path temporary = null;

        try
        {
            if(!Files.isDirectory(dir))
                Files.createDirectories(dir, ownerOnly("rwx------"));

            // The content is written to a file of its own that is then linked to the final name, which fails if another process
            // got there first: nobody can read a secret that is half written, and two creators end with the same one
            byte[] key = new byte[Protocol.SECRET_LENGTH];
            new SecureRandom().nextBytes(key);

            temporary = dir.resolve(file.getFileName() + "." + Long.toHexString(new SecureRandom().nextLong()) + ".tmp");
            Files.write(Files.createFile(temporary, ownerOnly("rw-------")), (hex(key) + "\n").getBytes(StandardCharsets.US_ASCII));

            try
            {
                Files.createLink(file, temporary);
            }
            catch(FileAlreadyExistsException e)
            {
                // Another process created it between the check and now: its secret is the one
            }
        }
        catch(IOException | UnsupportedOperationException e)
        {
            throw new FMPJConfigException("Cannot create the secret file " + file + " in " + dir + ": " + e, e);
        }
        finally
        {
            if(temporary != null)
            {
                try
                {
                    Files.deleteIfExists(temporary);
                }
                catch(IOException e)
                {
                    // a temporary file that stays is harmless: nobody else can read it
                }
            }
        }
    }

    private static java.nio.file.attribute.FileAttribute<?>[] ownerOnly(String permissions)
    {
        if(!FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
            return new java.nio.file.attribute.FileAttribute<?>[0];

        return new java.nio.file.attribute.FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(permissions))};
    }

    private static void checkPermissions(Path file)
    {
        if(!FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
            return;

        try
        {
            Set<PosixFilePermission> found = Files.getPosixFilePermissions(file);

            for(PosixFilePermission permission : found)
            {
                if(OTHERS.contains(permission))
                    throw new FMPJConfigException("The secret file " + file + " can be used by other users (permissions " + PosixFilePermissions.toString(found)
                            + "), so it is not a secret: run chmod 600 " + file);
            }
        }
        catch(IOException e)
        {
            throw new FMPJConfigException("Cannot check the permissions of the secret file " + file + ": " + e, e);
        }
    }

    private static byte[] decode(String text, String where)
    {
        if(text.length() != DIGITS)
            throw malformed(where);

        byte[] key = new byte[Protocol.SECRET_LENGTH];

        for(int i = 0; i < key.length; i++)
        {
            int high = Character.digit(text.charAt(2 * i), 16);
            int low = Character.digit(text.charAt(2 * i + 1), 16);

            if(high < 0 || low < 0)
                throw malformed(where);

            key[i] = (byte) (high << 4 | low);
        }

        return key;
    }

    private static FMPJConfigException malformed(String where)
    {
        String advice = where.startsWith("The secret file") ? "; delete the file to make FastMPJ create a new secret"
                : ": --secret-stdin expects the secret, written by FastMPJ in its secret file, in the first line";

        return new FMPJConfigException(where + " does not hold a secret: expected 64 hexadecimal digits (32 bytes)" + advice);
    }

    /** The secret as the 64 hexadecimal digits that the file holds and that a daemon takes from its standard input. */
    public static String toText(byte[] secret)
    {
        return hex(secret);
    }

    private static String hex(byte[] bytes)
    {
        StringBuilder text = new StringBuilder(bytes.length * 2);

        for(byte b : bytes)
            text.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));

        return text.toString();
    }
}
