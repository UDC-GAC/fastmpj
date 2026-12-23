package es.udc.gac.fastmpj.runtime.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.StringTokenizer;

/* The command lines that the launchers run to start the daemons. They are built here, from plain
 * values, because the launchers need a configured FMPJ_HOME as soon as they are loaded.
 */
final class LaunchCommands
{
    private LaunchCommands()
    {
    }

    /* What follows the application: the JVM options, the class and the port of the daemon. */
    static String arguments(String arguments, int port)
    {
        if(arguments != null)
            return arguments+" -p "+port;

        return "-p "+port;
    }

    static List<String> splitOptions(String options)
    {
        List<String> tokens = new ArrayList<>();

        if(options != null)
        {
            StringTokenizer tokenizer = new StringTokenizer(options, " ");

            while(tokenizer.hasMoreTokens())
                tokens.add(tokenizer.nextToken());
        }

        return tokens;
    }

    /* The machines that are null are not launched. */
    static String nodeList(String[] machines)
    {
        StringBuilder list = new StringBuilder();

        for(String machine : machines)
        {
            if(machine != null)
            {
                if(list.length() != 0)
                    list.append(',');

                list.append(machine);
            }
        }

        return list.toString();
    }

    /* srun OPTIONS --nodes N --ntasks N --nodelist nodes application arguments: one task on each node,
     * so a single srun starts all the daemons. */
    static List<String> srun(String launcher, String options, String[] machines, String application, String arguments)
    {
        String nodes = nodeList(machines);
        String count = Integer.toString(nodes.isEmpty() ? 0 : nodes.split(",").length);
        List<String> command = new ArrayList<>();

        command.add(launcher);
        command.addAll(splitOptions(options));
        command.add("--nodes");
        command.add(count);
        command.add("--ntasks");
        command.add(count);
        command.add("--nodelist");
        command.add(nodes);
        command.add(application);
        command.addAll(splitOptions(arguments));

        return command;
    }

    /* qrsh OPTIONS machine "command": the command is run by the shell of the machine. */
    static List<String> qrsh(String launcher, String options, String machine, String shellCommand)
    {
        return ssh(launcher, options, machine, shellCommand);
    }

    /* The daemon for a Unix shell: the environment of FastMPJ and then the JVM. The paths can contain spaces, so they are
     * quoted, but not the JVM options, which are words of their own. */
    static String unixDaemonCommand(String fmpjHome, String javaHome, String display, String application, String libDir, String jvmOptions,
            String classpath, String javaClass, int port)
    {
        StringBuilder command = new StringBuilder("export FMPJ_HOME="+RemoteQuoting.shellWord(fmpjHome));

        if(javaHome != null)
            command.append(";export JAVA_HOME="+RemoteQuoting.shellWord(javaHome));

        if(display != null)
            command.append(";export DISPLAY="+RemoteQuoting.shellWord(display));

        command.append(";"+RemoteQuoting.shellWord(application));
        command.append(" -Djava.library.path="+RemoteQuoting.shellWord(libDir));
        command.append(" "+jvmOptions);
        command.append(" -cp "+RemoteQuoting.shellWord(classpath));
        command.append(" "+javaClass+" -p "+port);

        return command.toString();
    }

    /* The login shell of the user, which is what ssh and qrsh give the command to, need not be a Bourne shell: csh and fish do not
     * understand it. So it only has to start /bin/sh, with the command as one quoted word that all of them read alike: what is
     * special inside single quotes for some of them (the quote, the backslash in fish and "!" in csh) goes outside them, escaped. */
    static String forLoginShell(String shCommand)
    {
        return "exec /bin/sh -c '" + shCommand.replaceAll("['\\\\!]", "'\\\\$0'") + "'";
    }

    /* cscript vbscript /Command:application /Class:class+arguments /Hostname:machine OPTIONS */
    static List<String> cscript(String launcher, String vbscript, String options, String machine, String application, String javaClass, String arguments)
    {
        List<String> command = new ArrayList<>();

        command.add(launcher);
        command.add(vbscript);
        command.add("/Command:"+application);
        command.add("/Class:"+javaClass+" "+arguments);
        command.add("/Hostname:"+machine);
        command.addAll(splitOptions(options));

        return command;
    }

    /* ssh OPTIONS machine remoteCommand */
    static List<String> ssh(String launcher, String options, String machine, String remoteCommand)
    {
        List<String> command = new ArrayList<>();

        command.add(launcher);
        command.addAll(splitOptions(options));
        command.add(machine);
        command.add(remoteCommand);

        return command;
    }

    /* ssh OPTIONS machine shell /c "cd location&&environment&&application arguments": the shell of the Windows machine
     * gets the whole command quoted. */
    static List<String> sshWindows(String launcher, String options, String machine, String shell, String location, String environment, String application, String arguments)
    {
        return ssh(launcher, options, machine, RemoteQuoting.escapeQuotes(shell+" /c \"cd "+location+"&&"+environment+"&&"+application+" "+arguments+"\""));
    }
}
