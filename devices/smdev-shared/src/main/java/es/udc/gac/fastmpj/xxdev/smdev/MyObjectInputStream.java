package es.udc.gac.fastmpj.xxdev.smdev;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.net.URLClassLoader;

import es.udc.gac.fastmpj.xxdev.XxDevException;
/**
 * Finds the classes of the objects in the class loader of the thread that reads them: the threads of smdev load the application
 * with a class loader of their own.
 */
public class MyObjectInputStream extends ObjectInputStream {


    URLClassLoader urlCl;

    protected MyObjectInputStream() throws IOException {
    }

    public MyObjectInputStream(InputStream in) throws IOException {
        super(in);
    }

    public void setClassLoader(URLClassLoader ucl){
        urlCl = ucl;
    }


    @Override
    public Class<?> resolveClass(ObjectStreamClass desc) throws IOException {

        String name = desc.getName();
        try {
            URLClassLoader u = (URLClassLoader)Thread.currentThread().getContextClassLoader();
            return Class.forName(name, false, u);
        } catch (ClassNotFoundException ex) {
            throw new XxDevException(ex);
        }
    }
}
