package es.udc.gac.fastmpj.runtime.starter;

import java.util.Properties;


/* This class make System.properties thread local  */
public class FMPJThreadProperties extends Properties
{
    /**
     *
     */
    private static final long serialVersionUID = -8229621247843768602L;

    private final transient ThreadLocal<Properties> localProperties = new ThreadLocal<>()
    {
        @Override
        protected Properties initialValue()
        {
            return new Properties();
        }
    };

    public FMPJThreadProperties(Properties properties)
    {
        super(properties);
    }

    @Override
    public String getProperty(String key)
    {
        String localValue = localProperties.get().getProperty(key);
        return localValue == null ? super.getProperty(key) : localValue;
    }

    @Override
    public Object setProperty(String key, String value)
    {
        return localProperties.get().setProperty(key, value);
    }
}
