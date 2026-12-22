package mpi;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * A communication request, returned by a non-blocking operation and completed with {@code Wait}, {@code Test} or their variants.
 */
public class Request
{
    private Status status;
    private es.udc.gac.fastmpj.xxdev.Request request;
    private boolean isActive;
    /* The group that the sources of the statuses are ranked in: the one of the communicator of the operation */
    private Group group;
    /* What a receive of a derived type that is not dense does when it completes: the elements are put where the items of the type go. It runs once, the first time that the completion is seen */
    private Completion completion;

    interface Completion
    {
        void complete(Status status) throws MPIException;
    }

    Request()
    {
        this.request = null;
        this.status = null;
        this.isActive = false;
    }

    Request(es.udc.gac.fastmpj.xxdev.Request request, Group group)
    {
        this.status = null;
        this.request = request;
        this.isActive = true;
        this.group = group;
    }

    /* An operation that is complete when it starts, like one with MPI.PROC_NULL: there is nothing to wait for in the device */
    static Request completed(Status status)
    {
        Request request = new Request();

        request.status = status;
        request.isActive = true;

        return request;
    }

    /**
     * Waits for a request to complete.
     * <p>
     * Java binding of the MPI operation {@code MPI_WAIT}.
     * <p>
     * Blocks until the operation identified by the request is complete.
     * After the call returns, the request object becomes inactive.
     *
     * @return status object
     */
    public Status Wait() throws MPIException
    {
        if(!this.isActive)
            return new Status();

        if(this.request == null)
        {
            this.isActive = false;
            return this.status;
        }

        es.udc.gac.fastmpj.xxdev.Status statusAux = null;

        try
        {
            statusAux = this.request.iwait();
        }
        catch(XxDevException e)
        {
            /* The operation completed in failure (for example, a message longer than the receive): the request is no longer active */
            this.isActive = false;
            this.request = null;
            this.completion = null;
            throw MPIException.of(e);
        }

        this.status = completed(statusAux);
        this.isActive = false;
        this.request = null;

        if(!this.freed)
            landFreed();

        return this.status;
    }

    /**
     * Tests for the completion of a request.
     * <p>
     * Java binding of the MPI operation {@code MPI_TEST}.
     * <p>
     * Returns a status object if the operation identified by the request
     * is complete, or a null reference otherwise.
     * After the call, if the operation is complete (ie, if the return value
     * is non-null), the request object becomes an inactive request.
     *
     * @return status object or null reference
     */
    public Status Test()  throws MPIException
    {
        if(!this.freed)
            landFreed();

        if(!this.isActive)
            return new Status();

        if(this.request == null)
            return Wait();

        if(this.status != null)
            return this.status;

        es.udc.gac.fastmpj.xxdev.Status statusAux = null;

        try
        {
            statusAux = this.request.itest();
        }
        catch(XxDevException e)
        {
            this.isActive = false;
            this.request = null;
            throw MPIException.of(e);
        }

        if(statusAux == null)
            return null;

        this.status = Wait();

        return this.status;
    }

    /**
     * Non-destructive test for the completion of a request.
     * <p>
     * Java binding of the MPI operation {@code MPI_REQUEST_GET_STATUS}.
     * <p>
     * Unlike Test, the request object does not becomes inactive.
     *
     * @return status object or null reference
     */
    public Status Get_status()  throws MPIException
    {
        if(!this.isActive)
            return new Status();

        if(this.status != null)
            return this.status;

        es.udc.gac.fastmpj.xxdev.Status statusAux = null;

        try
        {
            statusAux = this.request.itest();
        }
        catch(XxDevException e)
        {
            throw MPIException.of(e);
        }

        if(statusAux == null)
            return null;

        this.status = completed(statusAux);

        return this.status;
    }

    /**
     * Test if request object is void.
     * <p>
     * Note that {@code Is_null} is always false on instances of the subclass Prequest.
     *
     * @return true if the request object is void, false otherwise
     */
    public boolean Is_null() throws MPIException
    {
        return !this.isActive;
    }

    /**
     * Tests for completion of either one or none of the operations associated
     * with active requests.
     * <p>
     * Java binding of the MPI operation {@code MPI_TESTANY}.
     * <p>
     * If some request completed, the index in {@code array_of_requests}
     * for that request can be obtained from the returned status object
     * through the {@code Status.index} field. The corresponding element of
     * {@code array_of_requests} becomes inactive.
     * If no request completed, {@code Testany} returns a null reference.
     * The array of requests may contain inactive requests. If the list contains
     * no active requests, the method immediately returns a status in which the
     * index field is MPI.UNDEFINED.
     *
     * @param array_of_requests array of requests
     * @return status object or null reference
     */
    public static Status Testany(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Testany", array_of_requests);
        Status s = null;
        boolean anyActive = false;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if (array_of_requests[i] == null || !array_of_requests[i].isActive)
                continue;

            anyActive = true;
            s = array_of_requests[i].Test();

            if (s != null)
            {
                s.setIndex(i);
                return s;
            }
        }

        return anyActive ? null : new Status();
    }

    /**
     * Blocks until all of the operations associated with the active
     * requests in the array have completed.
     * <p>
     * Java binding of the MPI operation {@code MPI_WAITALL}.
     * <p>
     * The result array will be the same size as {@code array_of_requests}.
     * On exit, requests become inactive.  If the <em>input</em> value of
     * {@code arrayOfRequests} contains any inactive requests, corresponding
     * elements of the result array will contain null status references.
     *
     * @param array_of_requests array of requests
     * @return array of status objects
     */
    public static Status[] Waitall(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Waitall", array_of_requests);
        Status[] s = new Status[array_of_requests.length];
        int completed=0;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if (array_of_requests[i] == null || !array_of_requests[i].isActive)
            {
                s[i] = null;
                completed++;
            }
        }
        while(completed!=array_of_requests.length)
        {
            for (int i = 0; i < array_of_requests.length; i++)
            {
                if (s[i] != null || array_of_requests[i] == null || !array_of_requests[i].isActive)
                    continue;

                s[i] = array_of_requests[i].Test();

                if(s[i] != null)
                    completed++;
            }
        }
        return s;
    }

    /**
     * Blocks until one of the operations associated with the active
     * requests in the array has completed.
     * <p>
     * Java binding of the MPI operation {@code MPI_WAITANY}.
     * <p>
     * The index in {@code array_of_requests} for the request that completed
     * can be obtained from the returned status object through the
     * {@code Status.index} field. The corresponding element
     * of {@code array_of_requests} becomes inactive. The array of requests may
     * contain inactive requests. If the list contains no active requests, the
     * method immediately returns a status in which the index field is MPI.UNDEFINED.

     *
     * @param array_of_requests array of requests
     * @return status object
     */
    public static Status Waitany(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Waitany", array_of_requests);
        Status s = null;
        boolean anyActive = false;
        boolean completed = false;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if(array_of_requests[i] != null && array_of_requests[i].isActive)
            {
                anyActive = true;
                break;
            }
        }

        if(anyActive == false)
            return new Status();

        SpinWait wait = new SpinWait();

        do
        {
            for (int i = 0; i < array_of_requests.length; i++)
            {
                if (array_of_requests[i] == null || !array_of_requests[i].isActive)
                    continue;

                s = array_of_requests[i].Test();

                if (s != null)
                {
                    s.setIndex(i);
                    completed = true;
                    break;
                }
            }

            if(!completed)
                wait.pause();
        }while(completed == false);

        return s;
    }

    /**
     * Tests for completion of <em>all</em> of the operations associated
     * with active requests.
     * <p>
     * Java binding of the MPI operation {@code MPI_TESTALL}.
     * <p>
     * If all operations have completed, the exit values of the argument array
     * and the result array are as for {@code Waitall}.  If any
     * operation has not completed, the result value is null and no
     * element of the argument array is modified.
     *
     * @param array_of_requests array of requests
     * @return array of status objects
     */
    public static Status[] Testall(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Testall", array_of_requests);
        Status aux = null;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if (array_of_requests[i] != null && array_of_requests[i].isActive)
            {
                //test doesnt call Wait()
                aux = array_of_requests[i].Get_status();

                if (aux == null)
                    return null;
            }
        }

        Status[] s = new Status[array_of_requests.length];

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if (array_of_requests[i] != null && array_of_requests[i].isActive)
                s[i] = array_of_requests[i].Wait();
        }
        return s;
    }

    /**
     * Blocks until at least one of the operations associated with the active
     * requests in the array has completed.
     * <p>
     * Java binding of the MPI operation {@code MPI_WAITSOME}.
     * <p>
     * The size of the result array will be the number of operations that
     * completed. The index in {@code array_of_requests} for each request that
     * completed can be obtained from the {@code index} field of the returned
     * status object. The corresponding element in
     * {@code array_of_requests} becomes inactive.
     * <p>
     * If array of requests list contains no active requests, {@code Waitsome}
     * immediately returns a null reference.
     *
     * @param array_of_requests array of requests
     * @return array of status objects
     */
    public static Status[] Waitsome(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Waitsome", array_of_requests);
        boolean anyActive = false;
        boolean completed = false;
        Status s = null;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if(array_of_requests[i] != null && array_of_requests[i].isActive)
            {
                anyActive = true;
                break;
            }
        }

        if(anyActive == false)
            return null;

        ArrayList<Status> list = new ArrayList<>();

        SpinWait wait = new SpinWait();

        do
        {
            for (int i = 0; i < array_of_requests.length; i++)
            {
                if (array_of_requests[i] == null || !array_of_requests[i].isActive)
                    continue;

                s = array_of_requests[i].Test();

                if (s != null)
                {
                    s.setIndex(i);
                    list.add(s);
                    completed = true;
                }
            }

            if(!completed)
                wait.pause();
        }while(completed == false);

        return list.toArray(new Status[0]);
    }

    /**
     * Behaves like {@code Waitsome}, except that it returns immediately.
     * <p>
     * Java binding of the MPI operation {@code MPI_TESTSOME}.
     * <p>
     * If no operation has completed, {@code TestSome} returns an array of
     * length zero and elements of {@code array_of_requests} are unchanged.
     * If {@code array_of_requests} contains no active requests, it returns a
     * null reference, as {@code Waitsome} does (MPI-1.3 3.7.5: {@code outcount}
     * is {@code MPI_UNDEFINED}, which is not the same as 0).
     * Otherwise, arguments and return value are as for {@code Waitsome}.
     *
     * @param array_of_requests array of requests
     * @return array of status objects
     */
    public static Status[] Testsome(Request[] array_of_requests) throws MPIException
    {
        checkRequests("Testsome", array_of_requests);
        ArrayList<Status> list = new ArrayList<>();
        Status s = null;
        boolean anyActive = false;

        for (int i = 0; i < array_of_requests.length; i++)
        {
            if (array_of_requests[i] == null || !array_of_requests[i].isActive)
                continue;

            anyActive = true;
            s = array_of_requests[i].Test();

            if (s != null)
            {
                s.setIndex(i);
                list.add(s);
            }
        }

        if(!anyActive)
            return null;

        return list.toArray(new Status[0]);
    }

    /**
     * Mark a pending nonblocking communication for cancellation.
     * <p>
     * Java binding of the MPI operation {@code MPI_CANCEL}.
     * <p>
     * <strong>Not implemented in the current release.</strong>
     */
    public void Cancel() throws MPIException
    {
        throw new MPIErrOther("Not Implemented in the current release");
    }

    /**
     * Set the request object to be void.
     * <p>
     * Java binding of the MPI operation {@code MPI_REQUEST_FREE}.
     * <p>
     * The communication that the request stands for is not cancelled: it completes normally (MPI-1.3 3.7.3). The message of a receive that is freed is in the buffer
     * after the first call of the library that completes a communication ({@code Wait}, {@code Test}, {@code Recv}, {@code Free}...) once the message has arrived;
     * some devices put it there sooner.
     */
    public void Free()
    {
        if(this.isActive && this.request != null)
        {
            /* The device has not finished with the communication, and nobody is going to test this request: a receive of a type that is not dense has still to put its elements where the items go, and
             * with a native MPI (mpidev) the data of any receive is copied to the array when the request completes */
            Request freedRequest = new Request(this.request, this.group);

            freedRequest.completion = this.completion;
            freedRequest.freed = true;

            synchronized(freedRequests)
            {
                freedRequests.add(freedRequest);
                anyFreed = true;
            }
        }

        this.completion = null;
        this.request = null;
        this.isActive = false;
        this.status = null;

        landFreed();
    }

    /*
     * The requests that were freed while they were active: when the device has finished with them, a receive puts its message in the buffer. No thread of the library waits for them
     * (a native MPI cannot be called from two threads at once), so a call that completes a communication sees to them.
     */
    private static final List<Request> freedRequests = new ArrayList<>();
    private static volatile boolean anyFreed;
    private boolean freed;

    static void landFreed()
    {
        if(!anyFreed)
            return;

        synchronized(freedRequests)
        {
            for(Iterator<Request> it = freedRequests.iterator(); it.hasNext();)
            {
                try
                {
                    if(it.next().Test() == null)
                        continue;
                }
                catch(MPIException | XxDevException e)
                {
                    /* Nobody is waiting for the result: a receive that fails leaves its buffer as it was */
                }

                it.remove();
            }

            anyFreed = !freedRequests.isEmpty();
        }
    }

    /* The array may have null or inactive requests, which are not active ones (mpiJava 1.2 3.7), but it has to exist */
    static void checkRequests(String method, Request[] array_of_requests) throws MPIException
    {
        if(array_of_requests == null)
            throw new MPIErrArg("Error in Request." + method + "() method: the array of requests is null.");
    }

    /* Wait and Get_status are the ways to see that the operation of the device is complete: whichever comes first builds the status and puts the received elements */
    private Status completed(es.udc.gac.fastmpj.xxdev.Status statusAux) throws MPIException
    {
        Status completed = new mpi.Status(rankOf(statusAux.getSource().getRank()),statusAux.getTag(),statusAux.getBytes(),statusAux.getNumObj());
        Completion pending = this.completion;

        this.completion = null;

        if(pending != null)
        {
            try
            {
                pending.complete(completed);
            }
            catch(MPIException e)
            {
                this.isActive = false;
                this.request = null;
                throw e;
            }
        }

        return completed;
    }

    private int rankOf(int uniqueRank)
    {
        return this.group == null ? uniqueRank : this.group.rankOf(uniqueRank);
    }

    /* GETTER/SETTERS */
    void setCompletion(Completion completion)
    {
        this.completion = completion;
    }

    Completion getCompletion()
    {
        return completion;
    }

    void setGroup(Group group)
    {
        this.group = group;
    }

    void setStatus(Status status)
    {
        this.status = status;
    }

    void setRequest(es.udc.gac.fastmpj.xxdev.Request request)
    {
        this.request = request;
    }

    void setActive(boolean isActive)
    {
        this.isActive = isActive;
    }

    Status getStatus()
    {
        return status;
    }

    es.udc.gac.fastmpj.xxdev.Request getRequest()
    {
        return request;
    }
}
