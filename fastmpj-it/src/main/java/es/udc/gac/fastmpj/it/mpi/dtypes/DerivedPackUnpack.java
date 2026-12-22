package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Status;

/**
 * {@code Pack}, {@code Unpack} and {@code Pack_size} with the derived types that are not contiguous (MPI-1.3 3.13, mpiJava 1.2 3.13): the packed bytes are the ones of the elements of the items in
 * the order of the message, so packing the items of a type gives the same bytes as packing the elements that it picks as basic ones, and unpacking puts the elements where the items go and
 * leaves the rest of the array as it was. It is checked with the same shapes as the messages ({@link DerivedComm}) for every basic type, with offsets and positions that are not zero, with several
 * packs one after another, packing with a type and unpacking with basic elements and the other way round, and with the packed bytes sent as {@code MPI.PACKED} and unpacked as a type. A pack
 * that does not fit what it is given, or an unpack that has too few bytes, is an {@code MPIException} and changes nothing. {@code Pack_size} counts the elements of the items, not their extent, and
 * it is an error when the basic type is {@code MPI.OBJECT}.
 */
@MpiProgram(np = {1, 2})
public class DerivedPackUnpack
{
    private static final class Shape
    {
        final String name;
        final Datatype type;
        final Model model;

        Shape(String name, Datatype type, Model model) throws MPIException
        {
            this.name = name;
            this.type = type;
            this.model = model;
            type.Commit();
        }
    }

    private static List<Shape> shapes(Datatype base) throws MPIException
    {
        Model one = Model.basic();
        int[] indexedLengths = {2, 1, 3}, indexedDisps = {6, 0, 3}, hindexedLengths = {1, 2}, hindexedDisps = {7, 2};
        Datatype pair = Datatype.Contiguous(2, base);
        Datatype spaced = Datatype.Vector(2, 1, 3, base);
        List<Shape> shapes = new ArrayList<>();

        pair.Commit();
        spaced.Commit();
        shapes.add(new Shape("a vector", Datatype.Vector(3, 2, 4, base), Model.vector(3, 2, 4, one)));
        shapes.add(new Shape("an hvector", Datatype.Hvector(2, 3, 5, base), Model.hvector(2, 3, 5, one)));
        shapes.add(new Shape("an indexed", Datatype.Indexed(indexedLengths, indexedDisps, base), Model.indexed(indexedLengths, indexedDisps, one)));
        shapes.add(new Shape("an hindexed", Datatype.Hindexed(hindexedLengths, hindexedDisps, base), Model.hindexed(hindexedLengths, hindexedDisps, one)));
        shapes.add(new Shape("a vector of pairs", Datatype.Vector(2, 1, 3, pair), Model.vector(2, 1, 3, Model.contiguous(2, one))));
        shapes.add(new Shape("a contiguous type of vectors", Datatype.Contiguous(2, spaced), Model.contiguous(2, Model.vector(2, 1, 3, one))));

        return shapes;
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Datatype base : Values.TYPES)
            for(Shape shape : shapes(base))
                roundTrip(shape, base);

        sequence();
        sizes();
        failures();
        sent();

        Check.done();
        MPI.Finalize();
    }

    /** The elements of the message of {@code count} items that start at {@code offset} in {@code array}, one after another. */
    private static Object picked(Shape shape, Datatype base, Object array, int offset, int count)
    {
        Object elements = Values.blank(base, count * shape.model.size());
        int next = 0;

        for(int i = 0; i < count; i++)
            for(int d : shape.model.disps)
                Array.set(elements, next++, Array.get(array, offset + i * shape.model.extent() + d));

        return elements;
    }

    private static int span(Shape shape, int offset, int count)
    {
        return offset + Math.max(0, count - 1) * Math.max(shape.model.extent(), 0) + shape.model.maxDisp() + 4;
    }

    /**
     * Packs 2 items at an offset into the middle of a byte array: the bytes are the ones of the picked elements packed as basic ones, then they are unpacked as the type (the elements are where the
     * items go and the rest is as it was) and as basic elements.
     */
    private static void roundTrip(Shape shape, Datatype base) throws Exception
    {
        int count = 2, size = count * shape.model.size();
        int offset = Math.max(0, -shape.model.minDisp()) + 3, position = 5;
        String text = shape.name + " of " + Values.name(base);
        Object source = Values.make(base, span(shape, offset, count), 5);
        Object elements = picked(shape, base, source, offset, count);
        byte[] viaType = new byte[position + 2000], viaElements = new byte[viaType.length];

        int end = MPI.COMM_WORLD.Pack(source, offset, count, shape.type, viaType, position);
        int endOfElements = MPI.COMM_WORLD.Pack(elements, 0, size, base, viaElements, position);

        Check.equal(endOfElements, end, text + ": position after packing the items");

        if(base != MPI.OBJECT)
        {
            Check.equal(viaElements, viaType, text + ": the bytes of the items that a pack took and the ones of their elements packed as basic ones");
            Check.that(end - position <= MPI.COMM_WORLD.Pack_size(count, shape.type), text + ": packed " + (end - position) + " bytes, more than Pack_size says");
        }

        // Unpacked as the type: the elements go where the items go and the rest of the array is as it was
        Object into = Values.make(base, span(shape, offset, count), 77), expected = Values.make(base, span(shape, offset, count), 77);

        for(int i = 0; i < count; i++)
            for(int d : shape.model.disps)
            {
                int at = offset + i * shape.model.extent() + d;

                Array.set(expected, at, Array.get(source, at));
            }

        int read = MPI.COMM_WORLD.Unpack(viaType, position, into, offset, count, shape.type);

        Check.equal(end, read, text + ": position after unpacking the items");
        Values.equal(base, expected, 0, into, 0, Array.getLength(into), text + ": the array after unpacking the items");

        // Unpacked as basic elements: the elements of the message, in order
        Object flat = Values.blank(base, size + 2);

        read = MPI.COMM_WORLD.Unpack(viaType, position, flat, 1, size, base);
        Check.equal(end, read, text + ": position after unpacking the elements of the items as basic ones");
        Values.equal(base, elements, 0, flat, 1, size, text + ": the elements of the items unpacked as basic ones");

        // Packed as basic elements and unpacked as the type
        Object again = Values.make(base, span(shape, offset, count), 77);

        read = MPI.COMM_WORLD.Unpack(viaElements, position, again, offset, count, shape.type);
        Check.equal(end, read, text + ": position after unpacking basic elements as items");
        Values.equal(base, expected, 0, again, 0, Array.getLength(again), text + ": the array after unpacking basic elements as items");
    }

    /** Several packs one after another into one array, with different types, are unpacked in the same order. */
    private static void sequence() throws Exception
    {
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT), indexed = Datatype.Indexed(new int[] {1, 2}, new int[] {4, 0}, MPI.DOUBLE);

        gaps.Commit();
        indexed.Commit();

        int[] ints = (int[]) Values.make(MPI.INT, 12, 1);
        double[] doubles = (double[]) Values.make(MPI.DOUBLE, 12, 2);
        byte[] bytes = new byte[MPI.COMM_WORLD.Pack_size(8, MPI.INT) + MPI.COMM_WORLD.Pack_size(6, MPI.DOUBLE)];
        int position = MPI.COMM_WORLD.Pack(ints, 1, 2, gaps, bytes, 0);
        int afterGaps = position;

        position = MPI.COMM_WORLD.Pack(doubles, 2, 2, indexed, bytes, position);
        Check.equal(8 * 4, afterGaps, "position after packing 2 items of a vector of ints");
        Check.equal(8 * 4 + 6 * 8, position, "position after packing 2 items of an indexed of doubles");

        int[] intsOut = new int[12];
        double[] doublesOut = new double[12];
        int read = MPI.COMM_WORLD.Unpack(bytes, 0, intsOut, 1, 2, gaps);

        Check.equal(afterGaps, read, "position after unpacking the vector");
        read = MPI.COMM_WORLD.Unpack(bytes, read, doublesOut, 2, 2, indexed);
        Check.equal(position, read, "position after unpacking the indexed");

        int[] expectedInts = new int[12];
        double[] expectedDoubles = new double[12];

        // The vector picks 0, 1, 3 and 4 of each 5 from 1; the indexed picks 4, then 0 and 1 of each 5 from 2 (its extent is 5)
        for(int i = 0; i < 2; i++)
            for(int d : new int[] {0, 1, 3, 4})
                expectedInts[1 + 5 * i + d] = ints[1 + 5 * i + d];

        for(int i = 0; i < 2; i++)
            for(int d : new int[] {4, 0, 1})
                expectedDoubles[2 + 5 * i + d] = doubles[2 + 5 * i + d];

        Check.equal(expectedInts, intsOut, "the ints after unpacking the vector");
        Check.equal(expectedDoubles, doublesOut, "the doubles after unpacking the indexed");
    }

    /** {@code Pack_size} counts elements, like the size of the type, not the extent: a vector of 2 items of 4 ints is 8 ints in 10 places. */
    private static void sizes() throws Exception
    {
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT), objects = Datatype.Vector(2, 1, 2, MPI.OBJECT), pairs = Datatype.Contiguous(2, MPI.OBJECT);

        gaps.Commit();
        objects.Commit();
        pairs.Commit();

        int one = MPI.COMM_WORLD.Pack_size(1, MPI.INT);

        Check.equal(8 * one, MPI.COMM_WORLD.Pack_size(2, gaps), "Pack_size of 2 items of a vector of 4 ints");
        Check.equal(0, MPI.COMM_WORLD.Pack_size(0, gaps), "Pack_size of no items of a vector");

        // The size of an object is not known without serializing it, so there is no bound for a type of objects, derived or not
        Members.rejects("Pack_size of a vector of objects", () -> MPI.COMM_WORLD.Pack_size(2, objects));
        Members.rejects("Pack_size of a contiguous type of objects", () -> MPI.COMM_WORLD.Pack_size(2, pairs));
    }

    /** What does not fit is an error that changes nothing. */
    private static void failures() throws Exception
    {
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT);
        int[] ints = (int[]) Values.make(MPI.INT, 12, 3);
        byte[] out = new byte[100];

        gaps.Commit();

        Members.rejects("a pack of 2 items from an array of 9", () -> MPI.COMM_WORLD.Pack(new int[9], 0, 2, gaps, out, 0));
        Members.rejects("a pack of 2 items from an array of 12 at the offset 3", () -> MPI.COMM_WORLD.Pack(ints, 3, 2, gaps, out, 0));
        Members.rejects("a pack of 2 items into 31 bytes", () -> MPI.COMM_WORLD.Pack(ints, 0, 2, gaps, new byte[31], 0));
        Members.rejects("a pack of 2 items into 40 bytes from the position 9", () -> MPI.COMM_WORLD.Pack(ints, 0, 2, gaps, new byte[40], 9));
        Check.equal(new byte[100], out, "the bytes after the packs that failed");

        byte[] packed = new byte[40];
        int[] into = (int[]) Values.make(MPI.INT, 12, 77), nine = (int[]) Values.make(MPI.INT, 9, 77);

        MPI.COMM_WORLD.Pack(ints, 0, 2, gaps, packed, 0);
        Members.rejects("an unpack of 2 items from 31 bytes", () -> MPI.COMM_WORLD.Unpack(new byte[31], 0, into, 0, 2, gaps));
        Members.rejects("an unpack of 2 items from the position 9 of 40 bytes", () -> MPI.COMM_WORLD.Unpack(packed, 9, into, 0, 2, gaps));
        Members.rejects("an unpack of 2 items into an array of 9", () -> MPI.COMM_WORLD.Unpack(packed, 0, nine, 0, 2, gaps));
        Members.rejects("an unpack of 2 items into an array of 12 at the offset 3", () -> MPI.COMM_WORLD.Unpack(packed, 0, into, 3, 2, gaps));
        Check.equal((int[]) Values.make(MPI.INT, 12, 77), into, "the array after the unpacks that failed");
        Check.equal((int[]) Values.make(MPI.INT, 9, 77), nine, "the array of 9 after the unpack of 2 items that failed");

        // A derived type of MPI.PACKED takes bytes, as one of MPI.BYTE does (mpiJava 1.2 3.2)
        Datatype packedPairs = Datatype.Vector(2, 1, 2, MPI.PACKED);
        byte[] picked = new byte[2], source = {10, 11, 12, 13};

        Check.equal(2, MPI.COMM_WORLD.Pack(source, 0, 1, packedPairs, out, 0), "position after packing a vector of MPI.PACKED");
        Check.equal(2, MPI.COMM_WORLD.Unpack(out, 0, picked, 0, 2, MPI.BYTE), "position after unpacking it as bytes");
        Check.equal(new byte[] {10, 12}, picked, "the bytes that a vector of MPI.PACKED packs");
    }

    /** The packed bytes of a vector are a message of {@code MPI.PACKED}; the other rank unpacks it as the type and as basic elements. */
    private static void sent() throws Exception
    {
        if(MPI.COMM_WORLD.Size() < 2 || MPI.COMM_WORLD.Rank() > 1)
            return;

        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT);
        int[] source = (int[]) Values.make(MPI.INT, 12, 9);

        gaps.Commit();

        if(MPI.COMM_WORLD.Rank() == 0)
        {
            byte[] bytes = new byte[8 * 4];
            int end = MPI.COMM_WORLD.Pack(source, 1, 2, gaps, bytes, 0);

            MPI.COMM_WORLD.Send(bytes, 0, end, MPI.PACKED, 1, 3000);
        }
        else
        {
            byte[] bytes = new byte[100];
            Status status = MPI.COMM_WORLD.Recv(bytes, 0, bytes.length, MPI.PACKED, 0, 3000);
            int[] into = (int[]) Values.make(MPI.INT, 12, 77), expected = (int[]) Values.make(MPI.INT, 12, 77), flat = new int[8];

            Check.equal(8 * 4, status.Get_count(MPI.PACKED), "bytes of the packed message");

            for(int i = 0; i < 2; i++)
                for(int d : new int[] {0, 1, 3, 4})
                    expected[1 + 5 * i + d] = source[1 + 5 * i + d];

            Check.equal(8 * 4, MPI.COMM_WORLD.Unpack(bytes, 0, into, 1, 2, gaps), "position after unpacking the message that was received as a vector");
            Check.equal(expected, into, "the array after unpacking the packed message as a vector");
            MPI.COMM_WORLD.Unpack(bytes, 0, flat, 0, 8, MPI.INT);
            Check.equal(new int[] {source[1], source[2], source[4], source[5], source[6], source[7], source[9], source[10]}, flat, "the packed message unpacked as ints");
        }
    }
}
