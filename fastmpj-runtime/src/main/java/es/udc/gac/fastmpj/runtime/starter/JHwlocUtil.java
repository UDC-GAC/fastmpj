package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.io.IOException;
import java.lang.System.Logger.Level;
import java.util.Calendar;

import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.jhwloc.HWLOC;
import es.udc.gac.jhwloc.HwlocTopology;

class JHwlocUtil
{
    private static final System.Logger LOG = FMPJLogging.getLogger(JHwlocUtil.class);

    private static HwlocTopology topo = null;
    private static String topologyFile = null;
    private static int ncores = 0;

    private JHwlocUtil(){}

    static int init()
    {
        if(topo != null)
            return 0;

        int rc;

        try
        {
            topo = new HwlocTopology();

            /* initialize a topology context */
            rc = topo.init();

            if(rc != 0)
            {
                final int code = rc;
                LOG.log(Level.WARNING, () -> "The hwloc topology cannot be initialized: returnCode=" + code);
                topo = null;
                return -1;
            }

            /* build the topology created and configured above */
            rc = topo.load();

            if(rc != 0)
            {
                final int code = rc;
                LOG.log(Level.WARNING, () -> "The hwloc topology cannot be loaded: returnCode=" + code);
                topo = null;
                return -1;
            }

            /* Get number of cores */
            ncores = topo.get_nbobjs_by_type(HWLOC.OBJ_CORE);

            LOG.log(Level.DEBUG, () -> "hwloc topology loaded: cores=" + ncores);

            /* Save topology file */
            createTopologyFile();
        }
        catch(Throwable e)
        {
            // The error says whether the jhwloc jar (NoClassDefFoundError) or the native library (UnsatisfiedLinkError) is the problem
            LOG.log(Level.WARNING, "The hwloc library cannot be used (is jhwloc installed?)", e);
            topo = null;
            return -1;
        }

        return 0;
    }

    static void destroy()
    {
        if(topo != null)
        {
            /* terminate this topology context */
            topo.destroy();
            topo = null;

            LOG.log(Level.DEBUG, "hwloc topology destroyed");
        }
    }

    static int getNumberOfCores()
    {
        return ncores;
    }

    static String getTopologyFile()
    {
        return topologyFile;
    }

    private static void createTopologyFile()
    {
        File file = null;
        String name = "topology";
        Calendar c = Calendar.getInstance();

        name += "_"+
        Integer.toString(c.get(Calendar.DATE))+
        "-"+Integer.toString(c.get(Calendar.MONTH)+1)+
        "-"+Integer.toString(c.get(Calendar.YEAR))+
        "_"+Integer.toString(c.get(Calendar.HOUR_OF_DAY))+
        "-"+Integer.toString(c.get(Calendar.MINUTE))+
        "-"+Integer.toString(c.get(Calendar.SECOND))+
        "-"+Integer.toString(c.get(Calendar.MILLISECOND))+
        "_";

        try
        {
            file = File.createTempFile(name, null);
            file.deleteOnExit();
        }
        catch(IOException ioe)
        {
            LOG.log(Level.WARNING, "Cannot create the temporary file for the hwloc topology", ioe);
            topologyFile = null;
            return;
        }

        topologyFile = file.getAbsolutePath();

        int rc = topo.export_xml(topologyFile);

        if (rc == -1)
        {
            final String failed = topologyFile;
            LOG.log(Level.WARNING, () -> "The hwloc topology cannot be exported to XML: file=" + failed);
            topologyFile = null;
            return;
        }

        LOG.log(Level.DEBUG, () -> "hwloc topology exported: file=" + topologyFile);
    }
}
