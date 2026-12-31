package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.net.ServerSocket;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** niodev needs two ports for each rank: a test that only looks at one of them fails now and then, when somebody else has the other. */
class PortsTest
{
    @Test
    void theTwoPortsOfEveryRankAreChecked() throws IOException
    {
        int base = Ports.freeRange(2);

        assertTrue(Ports.areFreeFor(2, base));

        for(int port = base; port < base + 4; port++)
            try(ServerSocket other = new ServerSocket(port))
            {
                assertFalse(Ports.areFreeFor(2, base), "the port " + (other.getLocalPort() - base) + " of the four is taken");
            }
    }
}
