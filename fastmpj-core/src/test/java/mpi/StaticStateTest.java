package mpi;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The static state of the package that nothing changes after the class is initialised is final. The predefined operations and
 * datatypes are singletons that compare by identity ({@code datatype == MPI.INT}), so two instances of one of them would
 * break the library: a final field made by the class initialiser cannot give two.
 */
class StaticStateTest
{
    private static final String[] SINGLETONS = { "Band", "Bor", "Bxor", "Land", "Lor", "Lxor", "Max", "Maxloc", "Min", "Minloc", "Prod", "Sum",
            "BooleanBasicDatatype", "ByteBasicDatatype", "CharBasicDatatype", "DoubleBasicDatatype", "FloatBasicDatatype",
            "IntBasicDatatype", "LbBasicDatatype", "LongBasicDatatype", "ObjectBasicDatatype", "PackedBasicDatatype",
            "ShortBasicDatatype", "UbBasicDatatype" };

    private static Class<?> classOf(String name) throws ClassNotFoundException
    {
        return Class.forName("mpi." + name);
    }

    @Test
    void theInstanceOfEverySingletonIsFinal() throws Exception
    {
        List<String> mutable = new ArrayList<>();

        for(String name : SINGLETONS)
        {
            Field instance = classOf(name).getDeclaredField("instance");

            if(!Modifier.isStatic(instance.getModifiers()) || !Modifier.isFinal(instance.getModifiers()))
                mutable.add(name);
        }

        assertEquals(List.of(), mutable, "singletons whose instance can be reassigned");
    }

    @Test
    void everyThreadGetsTheSameInstance() throws Exception
    {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try
        {
            for(String name : SINGLETONS)
            {
                Method getInstance = classOf(name).getDeclaredMethod("getInstance");
                getInstance.setAccessible(true);
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Object>> results = new ArrayList<>();

                for(int i = 0; i < threads; i++)
                    results.add(pool.submit(() ->
                    {
                        go.await();
                        return getInstance.invoke(null);
                    }));

                go.countDown();
                Map<Object, Boolean> distinct = new IdentityHashMap<>();

                for(Future<Object> result : results)
                    distinct.put(result.get(), true);

                assertEquals(1, distinct.size(), name);
            }
        }
        finally
        {
            pool.shutdownNow();
        }
    }

    @Test
    void theCollectiveOptionsOfIntracommAreFinal()
    {
        int options = 0;

        for(Field field : Intracomm.class.getDeclaredFields())
            if(field.getName().startsWith("option") && Modifier.isStatic(field.getModifiers()))
            {
                options++;
                assertTrue(Modifier.isFinal(field.getModifiers()), field.getName() + " is not final");
            }

        assertEquals(14, options, "one option for each of the collectives");
    }
}
