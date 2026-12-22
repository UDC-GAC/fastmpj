package es.udc.gac.fastmpj.runtime.launcher;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

/**
 * The machines listed in a file: the machines file of the user and the files that the job schedulers (Grid Engine, PBS/Torque) write
 * for the job. Blank lines and lines that start with # are skipped. It is apart from the launchers so that it can be used without a
 * FastMPJ installation, which the initialization of {@link Launcher} needs.
 */
final class HostFiles
{
    private static final System.Logger LOG = FMPJLogging.getLogger(HostFiles.class);

    private HostFiles()
    {
    }

    /**
     * Reads a machines file, with one machine per line in the format hostname[:slots].
     *
     * A machine that is repeated is one machine with its slots added, because there is one daemon on each machine.
     *
     * @param defaultSlots the slots of a machine that has none
     */
    static List<FMPJMachine> readMachineFile(String path, int defaultSlots)
    {
        LOG.log(Level.DEBUG, () -> "Reading the hostfile: path=" + path);

        try(Reader reader = new FileReader(path))
        {
            return parseMachineFile(reader, path, defaultSlots);
        }
        catch(FileNotFoundException e)
        {
            throw new FMPJRuntimeException("Error with machines file: <"+path+">. File cannot be found.");
        }
        catch(IOException e)
        {
            throw new FMPJRuntimeException("Error reading machines file: <"+path+">", e);
        }
    }

    static List<FMPJMachine> parseMachineFile(Reader reader, String path, int defaultSlots) throws IOException
    {
        BufferedReader lines = new BufferedReader(reader);
        List<FMPJMachine> machines = new ArrayList<>();
        Map<String,FMPJMachine> byName = new HashMap<>();
        String line;
        int number = 0;

        while((line = lines.readLine()) != null)
        {
            number++;
            line = line.trim();

            if(isSkipped(line))
                continue;

            String entry = line;
            LOG.log(Level.TRACE, () -> "Hostfile entry: " + entry);

            /* hostname[:slots] */
            String[] tokens = line.split(":", -1);
            String name = tokens[0].trim();
            int slots = defaultSlots;

            if(tokens.length > 2 || name.isEmpty() || hasWhitespace(name))
                throw lineError("Error reading machines file: <"+path+">", number, line);

            if(tokens.length == 2)
            {
                try
                {
                    slots = Integer.parseInt(tokens[1].trim());
                }
                catch(NumberFormatException e)
                {
                    throw lineError("Error reading machines file: <"+path+">", number, line);
                }
            }

            FMPJMachine machine = byName.get(name);

            if(machine != null)
                machine.setSlots(machine.getSlots()+slots);
            else
            {
                machine = new FMPJMachine(name,slots);
                machines.add(machine);
                byName.put(name, machine);
            }
        }

        if(machines.isEmpty())
            throw new FMPJRuntimeException("The specified machines file <"+path+"> is empty");

        return machines;
    }

    /** Reads the $PE_HOSTFILE of Grid Engine and checks it against $NHOSTS and $NSLOTS. */
    static List<FMPJMachine> readPeHostfile(String path, int nhosts, int nslots)
    {
        LOG.log(Level.DEBUG, () -> "Reading the Grid Engine hostfile: PE_HOSTFILE=" + path);

        try(Reader reader = new FileReader(path))
        {
            return parsePeHostfile(reader, path, nhosts, nslots);
        }
        catch(FileNotFoundException e)
        {
            throw new FMPJRuntimeException("The Grid Engine launcher is not able to read the $PE_HOSTFILE. The $PE_HOSTFILE environment variable shows the file is located at: "+path);
        }
        catch(IOException e)
        {
            throw new FMPJRuntimeException("Error reading $PE_HOSTFILE: <"+path+">", e);
        }
    }

    /** A line of the $PE_HOSTFILE has the host name, the slots, the queue and the processor range, separated by whitespace. */
    static List<FMPJMachine> parsePeHostfile(Reader reader, String path, int nhosts, int nslots) throws IOException
    {
        BufferedReader lines = new BufferedReader(reader);
        List<FMPJMachine> machines = new ArrayList<>();
        String line;
        int number = 0;
        int total = 0;

        while((line = lines.readLine()) != null)
        {
            number++;
            line = line.trim();

            if(isSkipped(line))
                continue;

            String entry = line;
            LOG.log(Level.TRACE, () -> "Hostfile entry: " + entry);

            String[] tokens = line.split("\\s+");
            int slots;

            if(tokens.length < 2)
                throw lineError("Error reading $PE_HOSTFILE: <"+path+">", number, line);

            try
            {
                slots = Integer.parseInt(tokens[1]);
            }
            catch(NumberFormatException e)
            {
                throw lineError("Error reading $PE_HOSTFILE: <"+path+">", number, line);
            }

            total += slots;
            machines.add(new FMPJMachine(tokens[0],slots));
        }

        if(machines.isEmpty())
            throw new FMPJRuntimeException("No slots were found in the Grid Engine Parallel Environment. This is probably a setup issue, or could be due to a corrupted $PE_HOSTFILE.");

        if(machines.size() != nhosts)
            throw new FMPJRuntimeException("$NHOSTS <"+nhosts+"> is not equals to the number of nodes parsed <"+machines.size()+"> from $PE_HOSTFILE <"+path+">");

        if(total != nslots)
            throw new FMPJRuntimeException("$NSLOTS <"+nslots+"> is not equals to the number of slots parsed <"+total+"> from $PE_HOSTFILE <"+path+">");

        return machines;
    }

    /** Reads the $PBS_NODEFILE of PBS/Torque. */
    static List<FMPJMachine> readNodeFile(String path)
    {
        return readNodes(path).machines;
    }

    /** The TM node where the daemon of each host of the $PBS_NODEFILE is spawned, in the order of {@link #readNodeFile}. */
    static int[] readNodeIds(String path)
    {
        return readNodes(path).firstNodes;
    }

    private static Nodes readNodes(String path)
    {
        LOG.log(Level.DEBUG, () -> "Reading the PBS/Torque node file: PBS_NODEFILE=" + path);

        try(Reader reader = new FileReader(path))
        {
            return scanNodeFile(reader);
        }
        catch(FileNotFoundException e)
        {
            throw new FMPJRuntimeException("The PBS/Torque launcher is not able to read the $PBS_NODEFILE. The $PBS_NODEFILE environment variable shows the file is located at: "+path);
        }
        catch(IOException e)
        {
            throw new FMPJRuntimeException("Error reading $PBS_NODEFILE: <"+path+">", e);
        }
    }

    /** Every line of the $PBS_NODEFILE is a slot of its host, so a host with several slots is repeated. */
    static List<FMPJMachine> parseNodeFile(Reader reader, String path) throws IOException
    {
        return scanNodeFile(reader).machines;
    }

    /**
     * TM numbers the nodes of a job as the lines of the $PBS_NODEFILE, one for each slot, and a daemon is spawned on the node of the first
     * line of its host (which is not the number of slots of the hosts before it unless every host has the same number of them, or the hosts are not interleaved).
     */
    static int[] parseNodeIds(Reader reader, String path) throws IOException
    {
        return scanNodeFile(reader).firstNodes;
    }

    private static final class Nodes
    {
        final List<FMPJMachine> machines;
        final int[] firstNodes;

        Nodes(List<FMPJMachine> machines, int[] firstNodes)
        {
            this.machines = machines;
            this.firstNodes = firstNodes;
        }
    }

    private static Nodes scanNodeFile(Reader reader) throws IOException
    {
        BufferedReader lines = new BufferedReader(reader);
        List<FMPJMachine> machines = new ArrayList<>();
        List<Integer> firstNodes = new ArrayList<>();
        Map<String,FMPJMachine> byName = new HashMap<>();
        String line;
        int node = 0;

        while((line = lines.readLine()) != null)
        {
            line = line.trim();

            if(isSkipped(line))
                continue;

            String entry = line;
            LOG.log(Level.TRACE, () -> "Node file entry: " + entry);

            FMPJMachine machine = byName.get(line);

            if(machine != null)
                machine.setSlots(machine.getSlots()+1);
            else
            {
                machine = new FMPJMachine(line,1);
                machines.add(machine);
                firstNodes.add(node);
                byName.put(line, machine);
            }

            node++;
        }

        if(machines.isEmpty())
            throw new FMPJRuntimeException("No nodes were found in the $PBS_NODEFILE. This is probably a setup issue, could be due to a corrupted $PBS_NODEFILE, or is caused by having failed to obtain an allocation.");

        return new Nodes(machines, firstNodes.stream().mapToInt(Integer::intValue).toArray());
    }

    private static boolean isSkipped(String trimmedLine)
    {
        return trimmedLine.isEmpty() || trimmedLine.startsWith("#");
    }

    private static boolean hasWhitespace(String text)
    {
        return text.chars().anyMatch(Character::isWhitespace);
    }

    private static FMPJRuntimeException lineError(String what, int number, String line)
    {
        return new FMPJRuntimeException(what+" (line "+number+": "+line+")");
    }
}
