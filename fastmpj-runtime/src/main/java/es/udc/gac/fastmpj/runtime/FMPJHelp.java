package es.udc.gac.fastmpj.runtime;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.HelpFormatter;

/** {@code fmpjdhelp}: lists the commands. */
final class FMPJHelp
{
    static final CommandSpec SPEC = CommandSpec.of("fmpjdhelp", "Help", "List the FastMPJ commands", "");

    private FMPJHelp()
    {}

    static int run(CommandLine line)
    {
        System.out.print(HelpFormatter.formatCommands(FMPJ.specs()));
        return 0;
    }
}
