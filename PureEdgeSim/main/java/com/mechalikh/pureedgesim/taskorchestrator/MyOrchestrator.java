package com.mechalikh.pureedgesim.taskorchestrator;

import com.mechalikh.pureedgesim.simulationengine.Event;
import com.mechalikh.pureedgesim.simulationmanager.SimulationManager;
import com.mechalikh.pureedgesim.taskgenerator.Task;

/**
 * Default task placement policy, selected when the scenario uses this class as
 * its orchestrator. It supports one algorithm name: {@code MY_ALGORITHM}, which
 *
 * @author Luke Willey
 */

public class MyOrchestrator extends Orchestrator{
    public MyOrchestrator(SimulationManager simulationManager){
        super(simulationManager);
    }

    /**
     * Dispatches to the algorithm named in the scenario file.
     *
     * @param architecture the layers allowed by the architecture
     * @param task         the task to place
     * @return the index of the selected node in nodeList, or -1 when no placement is
     *         possible
     * @throws IllegalArgumentException if the algorithm name is unknown
     */
    protected int findComputingNode(String[] architecture, Task task){
        if ("MY_ALGORITHM".equals(algorithmName)){
            return myAlgorithm(architecture, task);
        }else {
            throw new IllegalArgumentException(getClass().getSimpleName() + " - Unknown orchestration algorithm '"
                    + algorithmName + "', please check the simulation parameters file...");
        }
    }


    /**
     * What does my algorithm do.
     *
     * @param architecture the layers allowed by the architecture
     * @param task         the task to place
     * @return the index of the selected node in nodeList, or -1 when no placement is
     *         possible
     */
    private int myAlgorithm(String[] architecture, Task task){
        int selected = -1;
        return selected;
    }

    /**
     * No-op in the default policy. Subclasses can override it to collect metrics
     * when a task completes.
     *
     * @param task the completed task
     */
    @Override
    public void resultsReturned(Task task){

    }

    /**
     * No-op: this orchestrator does not schedule events.
     *
     * @param e the event to process
     */
    @Override
    public void processEvent(Event e){

    }
}
