package es.udc.gac.fastmpj.runtime.allocation;

import java.util.List;

/** A machine that can run processes, and how many of them (its slots). */
public class FMPJMachine
{
    private String name;
    private int slots;

    public FMPJMachine(String name, int slots)
    {
        this.name = name;
        this.slots = slots;
    }

    public static void printFMPJMachineList(List<FMPJMachine> fmpjMachines)
    {
        for(int i=0;i<fmpjMachines.size();i++)
            System.out.println(fmpjMachines.get(i).getName()+" slots="+fmpjMachines.get(i).getSlots());
    }

    @Override
    public String toString()
    {
        return "Hostname: "+this.name+"\tNum Slots: "+this.slots;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getSlots() {
        return slots;
    }

    public void setSlots(int slots) {
        this.slots = slots;
    }
}
