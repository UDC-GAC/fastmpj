package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostFilesTest
{
    private static final int DEFAULT_SLOTS = 3;

    @TempDir
    Path dir;

    private static List<String> describe(List<FMPJMachine> machines)
    {
        List<String> out = new ArrayList<String>();

        for(FMPJMachine machine: machines)
            out.add(machine.getName()+":"+machine.getSlots());

        return out;
    }

    private static List<String> machineFile(String text) throws IOException
    {
        return describe(HostFiles.parseMachineFile(new StringReader(text), "hosts.txt", DEFAULT_SLOTS));
    }

    private static String machineFileError(String text) throws IOException
    {
        return assertThrows(FMPJRuntimeException.class, () -> HostFiles.parseMachineFile(new StringReader(text), "hosts.txt", DEFAULT_SLOTS)).getMessage();
    }

    private static List<String> peHostfile(String text, int nhosts, int nslots) throws IOException
    {
        return describe(HostFiles.parsePeHostfile(new StringReader(text), "pe_hostfile", nhosts, nslots));
    }

    private static String peHostfileError(String text, int nhosts, int nslots)
    {
        return assertThrows(FMPJRuntimeException.class, () -> HostFiles.parsePeHostfile(new StringReader(text), "pe_hostfile", nhosts, nslots)).getMessage();
    }

    private static List<String> nodeFile(String text) throws IOException
    {
        return describe(HostFiles.parseNodeFile(new StringReader(text), "nodes"));
    }

    private static List<Integer> nodeIds(String text) throws IOException
    {
        List<Integer> out = new ArrayList<Integer>();

        for(int id: HostFiles.parseNodeIds(new StringReader(text), "nodes"))
            out.add(id);

        return out;
    }

    private Path write(String name, String text) throws IOException
    {
        return Files.write(dir.resolve(name), text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aMachineWithoutSlotsHasTheDefaultNumberOfSlots() throws IOException
    {
        assertEquals(List.of("a:"+DEFAULT_SLOTS, "b:4", "c:2"), machineFile("a\nb:4\nc:2\n"));
    }

    @Test
    void commentsAndBlankLinesOfAMachineFileAreSkipped() throws IOException
    {
        assertEquals(List.of("a:3", "b:2"), machineFile("# the hosts\n\na\n   \n  # another comment\n\tb:2\n"));
    }

    @Test
    void theLinesOfAMachineFileMayEndInCarriageReturn() throws IOException
    {
        assertEquals(List.of("a:3", "b:2"), machineFile("a\r\nb:2\r\n"));
    }

    @Test
    void theSpacesAroundTheNameAndTheSlotsAreIgnored() throws IOException
    {
        assertEquals(List.of("a:3"), machineFile("  a : 3  \n"));
    }

    @Test
    void theSlotsOfARepeatedMachineAreAdded() throws IOException
    {
        assertEquals(List.of("a:5", "b:3"), machineFile("a:2\nb\na:3\n"));
    }

    @Test
    void aMachineFileWithoutMachinesIsAnErrorThatNamesTheFile() throws IOException
    {
        for(String text: new String[] { "", "\n\n", "# only a comment\n   \n" })
        {
            String message = machineFileError(text);

            assertTrue(message.contains("hosts.txt"), message);
            assertTrue(message.contains("empty"), message);
        }
    }

    @Test
    void aMalformedLineOfAMachineFileIsAnErrorThatShowsTheLine() throws IOException
    {
        for(String line: new String[] { "a:x", "a:", ":4", ":", "a:1.5", "a:99999999999", "host name", "a:2:3", "a:2 b" })
        {
            String message = machineFileError("ok\n# comment\n"+line+"\n");

            assertTrue(message.contains("hosts.txt"), line+": "+message);
            assertTrue(message.contains("line 3"), line+": "+message);
            assertTrue(message.contains(line), line+": "+message);
        }
    }

    @Test
    void aMachineFileIsReadFromItsPath() throws IOException
    {
        Path file = write("machines", "a:2\nb\na:1\n");

        assertEquals(List.of("a:3", "b:3"), describe(HostFiles.readMachineFile(file.toString(), DEFAULT_SLOTS)));
    }

    @Test
    void aMachineFileThatDoesNotExistIsAnErrorThatNamesIt()
    {
        String path = dir.resolve("missing").toString();
        String message = assertThrows(FMPJRuntimeException.class, () -> HostFiles.readMachineFile(path, DEFAULT_SLOTS)).getMessage();

        assertTrue(message.contains(path), message);
        assertTrue(message.contains("cannot be found"), message);
    }

    @Test
    void theHostfileOfGridEngineHasTheSlotsInTheSecondColumn() throws IOException
    {
        String text = "node1 4 all.q@node1 UNDEFINED\nnode2 2 all.q@node2 UNDEFINED\n";

        assertEquals(List.of("node1:4", "node2:2"), peHostfile(text, 2, 6));
    }

    @Test
    void theColumnsOfTheHostfileMayBeSeparatedByAnyWhitespace() throws IOException
    {
        assertEquals(List.of("node1:4", "node2:2"), peHostfile("  node1   4\tall.q@node1\nnode2\t2\n", 2, 6));
    }

    @Test
    void commentsAndBlankLinesOfTheHostfileAreSkipped() throws IOException
    {
        assertEquals(List.of("node1:4"), peHostfile("# comment\n\n   \n  # other\nnode1 4 all.q@node1 UNDEFINED\n", 1, 4));
    }

    @Test
    void aHostfileLineWithoutSlotsIsAnErrorThatShowsIt()
    {
        String message = peHostfileError("node1 4\nnode2\n", 2, 4);

        assertTrue(message.contains("PE_HOSTFILE"), message);
        assertTrue(message.contains("pe_hostfile"), message);
        assertTrue(message.contains("line 2"), message);
        assertTrue(message.contains("node2"), message);
    }

    @Test
    void aHostfileLineWithNonNumericSlotsIsAnErrorThatShowsIt()
    {
        for(String slots: new String[] { "x", "1.5", "99999999999" })
        {
            String message = peHostfileError("node1 "+slots+" all.q@node1\n", 1, 1);

            assertTrue(message.contains("PE_HOSTFILE"), slots+": "+message);
            assertTrue(message.contains("line 1"), slots+": "+message);
            assertTrue(message.contains("node1 "+slots), slots+": "+message);
        }
    }

    @Test
    void anEmptyHostfileIsAnError()
    {
        for(String text: new String[] { "", "# comment\n\n" })
            assertTrue(peHostfileError(text, 1, 1).contains("No slots were found"), text);
    }

    @Test
    void aHostfileWithAnotherNumberOfHostsThanNHostsIsAnError()
    {
        String message = peHostfileError("node1 4\nnode2 4\nnode3 4\n", 2, 12);

        assertTrue(message.contains("NHOSTS <2>"), message);
        assertTrue(message.contains("<3>"), message);
        assertTrue(message.contains("pe_hostfile"), message);
    }

    @Test
    void aHostfileWithAnotherNumberOfSlotsThanNSlotsIsAnError()
    {
        String message = peHostfileError("node1 4\nnode2 4\n", 2, 7);

        assertTrue(message.contains("NSLOTS <7>"), message);
        assertTrue(message.contains("<8>"), message);
        assertTrue(message.contains("pe_hostfile"), message);
    }

    @Test
    void aHostfileIsReadFromItsPath() throws IOException
    {
        Path file = write("pe_hostfile", "node1 4 all.q@node1 UNDEFINED\nnode2 4 all.q@node2 UNDEFINED\n");

        assertEquals(List.of("node1:4", "node2:4"), describe(HostFiles.readPeHostfile(file.toString(), 2, 8)));
    }

    @Test
    void aHostfileThatDoesNotExistIsAnErrorThatNamesIt()
    {
        String path = dir.resolve("missing").toString();
        String message = assertThrows(FMPJRuntimeException.class, () -> HostFiles.readPeHostfile(path, 1, 1)).getMessage();

        assertTrue(message.contains("PE_HOSTFILE"), message);
        assertTrue(message.contains(path), message);
    }

    @Test
    void everyLineOfTheNodeFileIsOneSlotOfItsHost() throws IOException
    {
        assertEquals(List.of("n1:3", "n2:1"), nodeFile("n1\nn1\nn2\nn1\n"));
    }

    @Test
    void theHostsOfTheNodeFileKeepTheOrderOfTheirFirstLine() throws IOException
    {
        assertEquals(List.of("b:1", "a:2", "c:1"), nodeFile("b\na\nc\na\n"));
    }

    @Test
    void theNodeFileIgnoresTheSpacesAroundTheNamesAndTheCarriageReturns() throws IOException
    {
        assertEquals(List.of("n1:3"), nodeFile("n1\r\nn1 \r\n  n1\n"));
    }

    @Test
    void commentsAndBlankLinesOfTheNodeFileAreSkipped() throws IOException
    {
        assertEquals(List.of("n1:2"), nodeFile("# comment\n\n   \n  # other\nn1\nn1\n"));
    }

    @Test
    void anEmptyNodeFileIsAnErrorThatNamesTheVariable()
    {
        for(String text: new String[] { "", "# comment\n\n  \n" })
            assertTrue(assertThrows(FMPJRuntimeException.class, () -> HostFiles.parseNodeFile(new StringReader(text), "nodes")).getMessage().contains("PBS_NODEFILE"), text);
    }

    @Test
    void aNodeFileIsReadFromItsPath() throws IOException
    {
        Path file = write("nodes", "n1\nn1\nn2\n");

        assertEquals(List.of("n1:2", "n2:1"), describe(HostFiles.readNodeFile(file.toString())));
    }

    // TM numbers the nodes of a job as the lines of the node file, one for each slot: the daemon of a host is spawned on the node of its first line
    @Test
    void theNodeOfAHostIsTheLineWhereItFirstAppears() throws IOException
    {
        // Three slots on n1 and one on n2: n2 is the node 3. The slots of a host times its position in the list (1) is the node of n1
        assertEquals(List.of(0, 3), nodeIds("n1\nn1\nn1\nn2\n"));
        assertEquals(List.of(0, 1, 4), nodeIds("n1\nn2\nn2\nn2\nn3\n"));
    }

    @Test
    void theNodeOfAHostIsItsFirstLineWhenTheHostsAreInterleaved() throws IOException
    {
        assertEquals(List.of(0, 1), nodeIds("n1\nn2\nn1\nn2\n"));
        assertEquals(List.of(0, 1, 2), nodeIds("b\na\nc\na\nb\n"));
        // The third host is on the line 3: the first line of the host before it plus its slots up to there would give 2
        assertEquals(List.of(0, 1, 3), nodeIds("n1\nn2\nn1\nn3\n"));
    }

    @Test
    void theLinesThatAreSkippedAreNotNodes() throws IOException
    {
        assertEquals(List.of(0, 2), nodeIds("# comment\n\n   \nn1\r\n  n1 \n# other\nn2\n"));
    }

    @Test
    void thereIsOneNodeForEachHostOfTheNodeFileInTheSameOrder() throws IOException
    {
        for(String text: new String[] { "n1\n", "n1\nn1\nn2\n", "b\na\nc\na\n", "n1\nn2\nn1\nn2\nn3\n" })
            assertEquals(HostFiles.parseNodeFile(new StringReader(text), "nodes").size(), nodeIds(text).size(), text);
    }

    @Test
    void anEmptyNodeFileHasNoNodesAndIsTheSameErrorAsForTheMachines()
    {
        for(String text: new String[] { "", "# comment\n\n  \n" })
            assertTrue(assertThrows(FMPJRuntimeException.class, () -> HostFiles.parseNodeIds(new StringReader(text), "nodes")).getMessage().contains("PBS_NODEFILE"), text);
    }

    @Test
    void theNodesAreReadFromThePathOfTheNodeFile() throws IOException
    {
        Path file = write("nodes", "n1\nn1\nn1\nn2\n");

        assertArrayEquals(new int[] { 0, 3 }, HostFiles.readNodeIds(file.toString()));
    }

    @Test
    void theNodesOfANodeFileThatDoesNotExistAreAnErrorThatNamesIt()
    {
        String path = dir.resolve("missing").toString();
        String message = assertThrows(FMPJRuntimeException.class, () -> HostFiles.readNodeIds(path)).getMessage();

        assertTrue(message.contains("PBS_NODEFILE"), message);
        assertTrue(message.contains(path), message);
    }

    @Test
    void aNodeFileThatDoesNotExistIsAnErrorThatNamesIt()
    {
        String path = dir.resolve("missing").toString();
        String message = assertThrows(FMPJRuntimeException.class, () -> HostFiles.readNodeFile(path)).getMessage();

        assertTrue(message.contains("PBS_NODEFILE"), message);
        assertTrue(message.contains(path), message);
    }
}
