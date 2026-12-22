package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.MPIException;
import mpi.Status;

/**
 * Packing and unpacking (MPI-1.1 3.13): items of different types are packed one after another into a byte array,
 * {@code Pack} returns the new position, {@code Pack_size} is an upper bound of what a pack needs, and {@code Unpack} reads
 * them in the same order and returns the position after them. The packed bytes can be sent as {@code MPI.PACKED}
 * and unpacked by the receiver, which gets the number of bytes from the status. Objects can be packed too
 * (FastMPJ extension). Every even rank sends to the next one.
 */
@MpiProgram(np = {1, 2, 4})
public class PackUnpack
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        int[] ints = (int[]) Values.make(MPI.INT, 10, rank);
        double[] doubles = (double[]) Values.make(MPI.DOUBLE, 6, rank);
        char[] chars = (char[]) Values.make(MPI.CHAR, 8, rank);

        int bound = MPI.COMM_WORLD.Pack_size(5, MPI.INT) + MPI.COMM_WORLD.Pack_size(3, MPI.DOUBLE) + MPI.COMM_WORLD.Pack_size(4, MPI.CHAR);

        Check.that(MPI.COMM_WORLD.Pack_size(5, MPI.INT) >= 5 * 4, "Pack_size of 5 ints is " + MPI.COMM_WORLD.Pack_size(5, MPI.INT));
        Check.that(MPI.COMM_WORLD.Pack_size(3, MPI.DOUBLE) >= 3 * 8, "Pack_size of 3 doubles is " + MPI.COMM_WORLD.Pack_size(3, MPI.DOUBLE));

        byte[] packed = new byte[bound];
        int position = 0;

        position = MPI.COMM_WORLD.Pack(ints, 2, 5, MPI.INT, packed, position);
        Check.that(position > 0 && position <= MPI.COMM_WORLD.Pack_size(5, MPI.INT), "position after packing 5 ints is " + position);

        int afterInts = position;

        position = MPI.COMM_WORLD.Pack(doubles, 1, 3, MPI.DOUBLE, packed, position);
        Check.that(position > afterInts, "the position did not advance when packing 3 doubles");

        position = MPI.COMM_WORLD.Pack(chars, 3, 4, MPI.CHAR, packed, position);
        Check.that(position <= bound, "packed " + position + " bytes, more than the upper bound " + bound);

        // Unpack here, in the same order and with other offsets
        int[] intsOut = new int[12];
        double[] doublesOut = new double[8];
        char[] charsOut = new char[9];
        int read = 0;

        read = MPI.COMM_WORLD.Unpack(packed, read, intsOut, 4, 5, MPI.INT);
        Check.equal(afterInts, read, "position after unpacking the ints");

        read = MPI.COMM_WORLD.Unpack(packed, read, doublesOut, 2, 3, MPI.DOUBLE);
        read = MPI.COMM_WORLD.Unpack(packed, read, charsOut, 1, 4, MPI.CHAR);
        Check.equal(position, read, "position after unpacking everything");
        Values.equal(MPI.INT, ints, 2, intsOut, 4, 5, "unpacked ints");
        Values.equal(MPI.DOUBLE, doubles, 1, doublesOut, 2, 3, "unpacked doubles");
        Values.equal(MPI.CHAR, chars, 3, charsOut, 1, 4, "unpacked chars");
        Check.equal(0, intsOut[3], "int before the unpacked ones");
        Check.equal(0, intsOut[9], "int after the unpacked ones");

        // MPI.PACKED is a type of bytes (mpiJava 1.2 3.2), and only MPI.OBJECT is refused by Pack_size (mpiJava 1.2 3.13): bytes packed as MPI.PACKED are copied as they are
        byte[] raw = (byte[]) Values.make(MPI.BYTE, 7, rank);
        byte[] rawPacked = new byte[MPI.COMM_WORLD.Pack_size(5, MPI.PACKED)];
        byte[] rawOut = new byte[7];

        Check.that(rawPacked.length >= 5, "Pack_size of 5 packed bytes is " + rawPacked.length);
        Check.equal(5, MPI.COMM_WORLD.Pack(raw, 1, 5, MPI.PACKED, rawPacked, 0), "position after packing 5 bytes as MPI.PACKED");
        Check.equal(5, MPI.COMM_WORLD.Unpack(rawPacked, 0, rawOut, 2, 5, MPI.PACKED), "position after unpacking 5 bytes as MPI.PACKED");
        Values.equal(MPI.BYTE, raw, 1, rawOut, 2, 5, "bytes packed and unpacked as MPI.PACKED");
        Check.equal(MPI.COMM_WORLD.Pack_size(5, MPI.BYTE), MPI.COMM_WORLD.Pack_size(5, MPI.PACKED), "Pack_size of 5 MPI.PACKED and of 5 MPI.BYTE");

        // Objects (a FastMPJ extension): their packed size comes from Pack_size(int, Object[]); with MPI.OBJECT the other one is an error
        Object[] objects = (Object[]) Values.make(MPI.OBJECT, 6, rank);
        int objectsBound = MPI.COMM_WORLD.Pack_size(3, objects);

        Check.that(objectsBound > 0, "Pack_size of 3 objects is " + objectsBound);

        boolean refused = false;

        try
        {
            MPI.COMM_WORLD.Pack_size(3, MPI.OBJECT);
        }
        catch(MPIException e)
        {
            refused = true;
        }

        Check.that(refused, "Pack_size(int, Datatype) with MPI.OBJECT did not fail");

        byte[] packedObjects = new byte[objectsBound + 64];
        int objectsEnd = MPI.COMM_WORLD.Pack(objects, 1, 3, MPI.OBJECT, packedObjects, 0);
        Object[] objectsOut = new Object[5];
        int objectsRead = MPI.COMM_WORLD.Unpack(packedObjects, 0, objectsOut, 2, 3, MPI.OBJECT);

        Check.equal(objectsEnd, objectsRead, "position after unpacking the objects");
        Values.equal(MPI.OBJECT, objects, 1, objectsOut, 2, 3, "unpacked objects");

        // Send the packed bytes
        if(size >= 2)
        {
            int peer = rank ^ 1;

            if(rank % 2 == 0)
            {
                MPI.COMM_WORLD.Send(packed, 0, position, MPI.PACKED, peer, 5);
            }
            else
            {
                byte[] received = new byte[2 * bound];
                Status status = MPI.COMM_WORLD.Recv(received, 0, received.length, MPI.PACKED, peer, 5);
                int[] sentInts = (int[]) Values.make(MPI.INT, 10, peer);
                double[] sentDoubles = (double[]) Values.make(MPI.DOUBLE, 6, peer);
                char[] sentChars = (char[]) Values.make(MPI.CHAR, 8, peer);

                Check.that(status.Get_count(MPI.PACKED) > 0, "count of the packed message is " + status.Get_count(MPI.PACKED));

                int[] i = new int[5];
                double[] d = new double[3];
                char[] c = new char[4];
                int at = 0;

                at = MPI.COMM_WORLD.Unpack(received, at, i, 0, 5, MPI.INT);
                at = MPI.COMM_WORLD.Unpack(received, at, d, 0, 3, MPI.DOUBLE);
                at = MPI.COMM_WORLD.Unpack(received, at, c, 0, 4, MPI.CHAR);
                Check.equal(position, at, "bytes unpacked from the message that was received");
                Values.equal(MPI.INT, sentInts, 2, i, 0, 5, "ints of the packed message");
                Values.equal(MPI.DOUBLE, sentDoubles, 1, d, 0, 3, "doubles of the packed message");
                Values.equal(MPI.CHAR, sentChars, 3, c, 0, 4, "chars of the packed message");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
