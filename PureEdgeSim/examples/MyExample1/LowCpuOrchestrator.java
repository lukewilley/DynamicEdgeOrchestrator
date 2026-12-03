package examples;

import com.mechalikh.pureedgesim.datacentersmanager.ComputingNode;
import com.mechalikh.pureedgesim.simulationengine.Event;
import com.mechalikh.pureedgesim.simulationmanager.SimulationManager;
import com.mechalikh.pureedgesim.taskgenerator.Task;
import com.mechalikh.pureedgesim.taskorchestrator.Orchestrator;

public class LowCpuOrchestrator extends Orchestrator {

    /**
     * Creates an orchestrator, registers it with the simulation manager, reads the
     * algorithm and architecture names from the scenario, and initializes the
     * candidate node list.
     *
     * @param simulationManager the simulation manager
     */
    public LowCpuOrchestrator(SimulationManager simulationManager) {
        super(simulationManager);
    }

    /**
     * Chooses the computing node that will execute the task.
     *
     * @param architectureLayers the layers allowed by the architecture
     * @param task               the task to place
     * @return the index of the selected node in {@link #nodeList}, or -1 when the
     * task cannot be placed
     */
    @Override
    protected int findComputingNode(String[] architectureLayers, Task task) {
        return lowestCpuUsage(architectureLayers, task);
    }

    /**
     * Selects the allowed candidate with the lowest CPU utilization.
     *
     * @param architecture the layers allowed by the architecture
     * @param task         the task to place
     * @return the index of the selected node in nodeList, or -1 when no placement is
     *         possible
     */
    protected int lowestCpuUsage(String[] architecture, Task task) {
        int bestIndex = -1;
        double lowestCpu = Double.MAX_VALUE;

        for (int i = 0; i < nodeList.size(); i++) {
            ComputingNode node = nodeList.get(i);
            if (node == null || !offloadingIsPossible(task, node, architecture)) {
                continue;
            }

            double cpuUtil = node.getCurrentCpuUtilization();
            // found node with lowest cpu utilization so far
            if (cpuUtil < lowestCpu) {
                lowestCpu = cpuUtil;
                bestIndex = i;
            }
        }

        if (bestIndex != -1) {
            if (task.getEdgeDevice() != null) {
                task.getEdgeDevice().setApplicationPlaced(false); // Clears any cached application placement on node
            }
        }
        return bestIndex;
    }


    /**
     * Called when the results of a task have returned to its edge device.
     * Subclasses use this callback to update algorithm state and metrics.
     *
     * @param task the completed task
     */
    @Override
    public void resultsReturned(Task task) {

    }

    /**
     * Processes an event delivered to this entity. Subclasses must handle every tag
     * they schedule and should ignore tags they do not recognize.
     *
     * @param e the event to process.
     */
    @Override
    protected void processEvent(Event e) {

    }
}
