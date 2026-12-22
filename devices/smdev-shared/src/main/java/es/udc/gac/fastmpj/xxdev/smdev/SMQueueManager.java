package es.udc.gac.fastmpj.xxdev.smdev;

import java.util.LinkedList;

import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * The messages that wait for a match: a fixed array that is used as two linked lists (the free positions and the ones in use) and,
 * when the array is full, a dynamic list. It is not thread-safe: the callers hold the lock of the process that owns the queues
 * ({@code SMDeviceUtils.lock}).
 */
public class SMQueueManager {

    private SMLinkedMessage [] queue;

    private int head;
    private int tail;
    private int nElements;// Only of the static queue
    private int staticCapacity;

    // Free positions
    private int freeHead;
    private int freeTail;
    private int freeElements;

    // Used when the static queue is full
    private LinkedList<SMMessage> dynamicQueue;
    private int dynamicElements;

    // Keeps the order of arrival between the static and the dynamic queue
    private long counter;

    public SMQueueManager(int defaultCapacity){
        if(defaultCapacity<2){
            throw new XxDevException("SMDEV: Default Queue Capacity too Low (less than 2)");
        }
        initialize(defaultCapacity);
    }

    private void removeFromStaticQueue(SMLinkedMessage m, int index){
        nElements--;
        // Take it out of the queue of used positions
        if(head== index){
            head = m.getNext();
        }
        else{
            queue[m.getPrev()].setNext(m.getNext());
        }
        if(tail==index){
            tail = m.getPrev();
        }
        else{
            queue[m.getNext()].setPrev(m.getPrev());
        }
    }

    private void addToFreeQueue(int index){
        if(freeTail!=-1)	queue[freeTail].setNext(index);
        queue[index].setPrev(freeTail);
        freeTail=index;
        queue[index].setNext(-1);
        freeElements++;
        if(freeHead==-1) freeHead = index;
    }


    private void initialize(int defaultCapacity){
        this.staticCapacity = defaultCapacity;
        queue = new SMLinkedMessage[staticCapacity];
        head = -1;
        tail = -1;
        nElements = 0;

        freeHead = 0;
        freeTail = staticCapacity-1;
        freeElements = staticCapacity;

        dynamicQueue = new LinkedList<>();
        dynamicElements = 0;
        counter = 0;

        queue[0] = new SMLinkedMessage(-1,1);
        for(int i = 1; i<(staticCapacity-1); i++){
            // All the positions start free
            queue[i] = new SMLinkedMessage(i-1,i+1);
        }
        queue[staticCapacity-1] = new SMLinkedMessage(staticCapacity-2,-1);
    }

    public void insert(SMRequest req){
        // Take a position from the free ones
        SMLinkedMessage insertMessage = null;
        int insertPoint=-1;
        if(freeElements>0){
            freeElements--;
            insertPoint = freeHead;
            insertMessage = queue[insertPoint];
            freeHead=insertMessage.getNext();
            if(freeHead!=-1)queue[freeHead].setPrev(-1);
            // The message
            insertMessage.setMessage(req.getTag(), req.getContext(), req.getSrc(), req);
            insertMessage.setCounter(counter);
            counter++;
            // Add it at the end of the queue of used positions
            if(head==-1){
                head=insertPoint;// It is the first
            }
            if(tail != -1){
                queue[tail].setNext(insertPoint);// It goes after the last one
            }
            insertMessage.setNext(-1);
            insertMessage.setPrev(tail);
            tail=insertPoint;
            nElements++;
        }
        else{
            SMMessage m = new SMMessage(req.getTag(), req.getContext(), req.getSrc(), req);
            m.setCounter(counter);
            counter++;
            this.dynamicQueue.add(m);
            this.dynamicElements++;
        }

    }

    public SMRequest deleteAndGet(int tag, int context, int src){
        int actual = -1;
        boolean end = false;
        SMLinkedMessage found = null;
        SMRequest result = null;
        if(this.dynamicElements>0) return dynamicDeleteAndGet(tag,context,src);

        if(nElements>0){

            actual = head;
            while(!end){
                if(queue[actual].compare(src,tag,context)){
                    found = queue[actual];
                    removeFromStaticQueue(found,actual);
                    result = found.getReq();
                    addToFreeQueue(actual);
                    end = true;

                }
                else{
                    if(tail==actual) end = true;
                    else actual = queue[actual].getNext();
                }
            }
        }

        return result;
    }
    public SMRequest check(int tag, int context, int src){
        int actual = -1;
        boolean end = false;
        SMLinkedMessage found = null;
        if(dynamicElements>0){
            return dynamicCheck(tag,context,src);
        }
        if(nElements>0){
            actual = head;
            while(!end){
                if(queue[actual].compare(src,tag,context)){
                    found = queue[actual];
                    return found.getReq();
                }
                else{
                    if(tail==actual){
                        end = true;
                    }
                    else{
                        actual = queue[actual].getNext();
                    }
                }
            }
            return null;
        }
        else{
            return null;
        }
    }

    protected SMRequest dynamicDeleteAndGet(int tag, int context, int src){
        int index;
        long counterS = -1, counterD = -1;
        int actual = -1;
        boolean end = false;
        boolean dynamic = false;
        SMLinkedMessage foundS = null;
        SMMessage foundD = null;
        if(nElements>0){
            actual = head;
            while(!end){
                if(queue[actual].compare(src,tag,context)){
                    foundS = queue[actual];
                    counterS = foundS.getCounter();
                    end = true;
                }
                else{
                    if(tail==actual){
                        end = true;
                    }
                    else{
                        actual = queue[actual].getNext();
                    }
                }
            }
        }
        index = dynamicQueue.indexOf(new SMMessage(tag,context,src,null));
        if(index!=-1){
            foundD = dynamicQueue.get(index);
            counterD = foundD.getCounter();
        }
        if(counterD==-1){
            if(counterS==-1) return null; // Nothing
            else dynamic = false; // The static one
        }
        else{
            if(counterS==-1) dynamic = true;
            else dynamic = (counterD<counterS);
        }

        if(!dynamic){
            SMRequest tmp = foundS.getReq();
            removeFromStaticQueue(foundS,actual);
            addToFreeQueue(actual);

            return tmp;
            }
        else{
            dynamicElements--;
            dynamicQueue.remove(index);
            return foundD.getReq();
        }

    }

    protected SMRequest dynamicCheck(int tag, int context, int src){
        int index;
        long counterS = -1, counterD = -1;
        int actual = -1;
        boolean end = false;
        SMLinkedMessage foundS = null;
        SMMessage foundD = null;
        if(nElements>0){
            actual = head;
            while(!end){
                if(queue[actual].compare(src,tag,context)){
                    foundS = queue[actual];
                    counterS = foundS.getCounter();
                    end = true;
                }
                else{
                    if(tail==actual){
                        end = true;
                    }
                    else{
                        actual = queue[actual].getNext();
                    }
                }
            }
        }
        index = dynamicQueue.indexOf(new SMMessage(tag,context,src,null));
        if(index!=-1){
            foundD = dynamicQueue.get(index);
            counterD = foundD.getCounter();
        }

        if(counterD==-1){
            if(counterS==-1) return null; // Nothing
            else return foundS.getReq(); // The static one
        }
        else{
            if(counterS==-1) return foundD.getReq();
            else {
                if(counterD<counterS) return foundD.getReq();
                else return foundS.getReq();
            }
        }
    }


}
