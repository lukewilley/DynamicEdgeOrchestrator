package examples;

import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.mechalikh.pureedgesim.datacentersmanager.ComputingNode;
import com.mechalikh.pureedgesim.locationmanager.Location;
import com.mechalikh.pureedgesim.scenariomanager.SimulationParameters;
import com.mechalikh.pureedgesim.simulationengine.Event;
import com.mechalikh.pureedgesim.simulationmanager.SimulationManager;
import com.mechalikh.pureedgesim.taskgenerator.Task;
import com.mechalikh.pureedgesim.taskorchestrator.Orchestrator;



public class DynamicEdgeOrchestrator extends Orchestrator {

    private static final String ACTION_NONE = "NONE";
    private static final String ACTION_HANDOVER = "HANDOVER";

    private static class UeState {
        public double last_log_time;
        String current_node;
        Double rssi_deg_since;
        Double rssi_healthy_since;
        double last_switch_time = -999.0;
        int tasks_on_current_node = 0;
        boolean initial_rssi_printed = false;
    }

    private static class ActionDecision {
        final String actionType;
        final ComputingNode target;
        final String reason;

        ActionDecision(String actionType, ComputingNode target, String reason) {
            this.actionType = actionType;
            this.target = target;
            this.reason = reason;
        }
    }

    // Policy feature flags (Algorithm 1)
    private static final boolean ENABLE_POOR_HO = true;
    private static final boolean ENABLE_NODE_STRESS = true;

    // Thresholds and timing parameters (Algorithm 1)
    private static final double MINIMAL_RSSI = -62.0;
    private static final double HYSTERESIS = 0.5;
    private static final double NODE_STRESS_THR = 0.75;
    private static final double GNB_STRESS_THR = 0.75;
    private static final double RSSI_RECOVERY_GRACE_SEC = 2.0;
    private static final double MIN_SWITCH_GAP_SEC = 5.0;

    private static final boolean LOG_DECISIONS = true;
    private static final double LOG_INTERVAL_SEC = 1.0;

    private final Map<Long, UeState> state_ues = new HashMap<>();
    private final Map<Integer, String> nodeByTaskId = new HashMap<>();
    private int handoverCount = 0;

    public DynamicEdgeOrchestrator(SimulationManager simulationManager) {
        super(simulationManager);
    }

    @Override
    protected int findComputingNode(String[] architectureLayers, Task task) {
        return orchestrate(architectureLayers, task);
    }

    /**
     * Orchestrates task placement for a user equipment (UE) device at the current
     * simulation clock by resolving or initializing the UE's current edge node, measuring
     * 5G RSSI and node/gNB stress, selecting a candidate target via
     * {@link #determineAction}, enforcing switch cooldowns, emitting diagnostic and
     * handover logs, and returning the selected target's index in {@code nodeList}.
     *
     * @param architecture the simulation architecture layers array
     * @param task         the {@link Task} requiring node assignment
     * @return the index of the target {@link ComputingNode} in {@code nodeList}, or
     *         {@code -1} if the UE or no valid computing node is available
     */
    protected int orchestrate(String[] architecture, Task task) {
        ComputingNode ue = task.getEdgeDevice();
        if (ue == null) {
            return -1;
        }

        double now = simulationManager.getSimulation().clock();
        long ueKey = ue.getId();
        UeState st = state_ues.computeIfAbsent(ueKey, id -> new UeState());

        ComputingNode curr = findNodeByKey(st.current_node);
        if (curr == null) {
            curr = findCandidateGnb(task, architecture, null);
            if (curr == null) {
                return -1;
            }
            st.current_node = nodeKey(curr);
            st.tasks_on_current_node = 0;
        } else {
            st.current_node = nodeKey(curr);
        }

        String currKey = nodeKey(curr);
        double rssi = estimateRssi(ue, curr);
        boolean nodeStressed = isNodeStressed(curr);
        boolean gnbStressed = isGnbStressed(curr);

        if (!st.initial_rssi_printed) {
            st.initial_rssi_printed = true;
            System.out.printf(
                    "%n[INIT_RSSI t=%.2f ue=%d node=%s pos=%s rssi=%.1f]%n",
                    now, ue.getId(), currKey, formatLocation(ue), rssi);
        }

        ComputingNode next = findCandidateGnb(task, architecture, currKey);

        ActionDecision decision = determineAction(st, ue, curr, next, rssi, nodeStressed, gnbStressed, now);
        ComputingNode targetNode = decision.target;
        if (targetNode == null) {
            targetNode = curr;
            decision = new ActionDecision(ACTION_NONE, curr, "FALLBACK_CURR");
        }

        String targetKey = nodeKey(targetNode);
        String prevKey = st.current_node;

        if (targetKey != null) {
            boolean wantsSwitch = ACTION_HANDOVER.equals(decision.actionType)
                    && prevKey != null
                    && !Objects.equals(targetKey, prevKey);
            boolean cooldownElapsed = (now - st.last_switch_time) >= MIN_SWITCH_GAP_SEC;

            if (wantsSwitch && cooldownElapsed) {
                ue.setApplicationPlaced(false);
                st.current_node = targetKey;
                st.rssi_deg_since = null;
                st.rssi_healthy_since = null;
                st.last_switch_time = now;
                st.tasks_on_current_node = 1;
                handoverCount++;
            } else {
                targetNode = curr;
                targetKey = prevKey;
                st.tasks_on_current_node++;
            }

            nodeByTaskId.put(task.getId(), targetKey);
        }

        if (LOG_DECISIONS) {
            double degElapsed = (st.rssi_deg_since == null) ? 0.0 : (now - st.rssi_deg_since);
            System.out.printf(
                    "%n[DEC t=%.2f ue=%d pos=%s curr=%s next=%s action=%s reason=%s rssi=%.1f deg=%.2fs stressed=%s hoTotal=%d]%n",
                    now,
                    ue.getId(),
                    formatLocation(ue),
                    currKey,
                    nodeKey(next),
                    decision.actionType,
                    decision.reason,
                    rssi,
                    degElapsed,
                    nodeStressed,
                    handoverCount);
        }

        return nodeList.indexOf(targetNode);
    }
    /**
     * Evaluates the P1 (poor RSSI handover) and P2 (node/gNB stress handover) decision
     * rules for a UE at simulation time {@code now} and returns an {@link ActionDecision}
     * specifying whether to perform a handover ({@code ACTION_HANDOVER}) or stay on the
     * current node ({@code ACTION_NONE}).
     *
     * P1 (Poor RSSI): When {@code ENABLE_POOR_HO} is enabled and {@code rssi}
     * falls below {@code MINIMAL_RSSI}, records or advances the degradation timer
     * ({@code rssi_deg_since}) and triggers {@code HANDOVER} to {@code next} once the
     * elapsed time reaches {@code HYSTERESIS}. Brief recoveries reset only after
     * {@code RSSI_RECOVERY_GRACE_SEC} of healthy readings.
     *
     * P2 (Node/gNB Stress): When {@code ENABLE_NODE_STRESS} is enabled and
     * {@code nodeStressed} or {@code gnbStressed} is true, hands over to a non-stressed
     * {@code next} candidate whose predicted RSSI is at least {@code MINIMAL_RSSI}.
     *
     * @param st           per-UE orchestration state tracking timers and current assignment
     * @param ue           the user equipment {@link ComputingNode}
     * @param curr         the currently assigned {@link ComputingNode}
     * @param next         the candidate alternative {@link ComputingNode}, or {@code null}
     * @param rssi         current 5G RSSI estimate (in dBm) on {@code curr}
     * @param nodeStressed whether {@code curr} is stressed under {@code NODE_STRESS_THR}
     * @param gnbStressed  whether the associated gNB/edge node is stressed under
     *                     {@code GNB_STRESS_THR}
     * @param now          current simulation clock time in seconds
     * @return an {@link ActionDecision} containing the target action, destination node,
     *         and decision reason
     */
    private ActionDecision determineAction(
            UeState st,
            ComputingNode ue,
            ComputingNode curr,
            ComputingNode next,
            double rssi,
            boolean nodeStressed,
            boolean gnbStressed,
            double now) {

        String nextKey = nodeKey(next);

        // P1: Handover — Poor RSSI
        if (ENABLE_POOR_HO && rssi < MINIMAL_RSSI) {
            st.rssi_healthy_since = null;
            if (st.rssi_deg_since == null) {
                st.rssi_deg_since = now;
                return new ActionDecision(ACTION_NONE, curr, "P1_HYSTERESIS_WAIT");
            }
            if ((now - st.rssi_deg_since) >= HYSTERESIS && next != null && nextKey != null) {
                st.rssi_deg_since = null;
                return new ActionDecision(ACTION_HANDOVER, next, "P1_POOR_RSSI");
            }
            return new ActionDecision(ACTION_NONE, curr, "P1_HYSTERESIS_WAIT");
        } else {
            if (st.rssi_deg_since != null) {
                if (st.rssi_healthy_since == null) {
                    st.rssi_healthy_since = now;
                }
                if ((now - st.rssi_healthy_since) >= RSSI_RECOVERY_GRACE_SEC) {
                    st.rssi_deg_since = null;
                    st.rssi_healthy_since = null;
                }
            }
        }

        // P2: Stressed current node / gNB -> move to healthier candidate with acceptable predicted RSSI
        if (ENABLE_NODE_STRESS && (nodeStressed || gnbStressed) && next != null && nextKey != null) {
            boolean nextHealthy = !isNodeStressed(next) && !isGnbStressed(next);
            double predictedRssi = estimateRssi(ue, next);
            if (nextHealthy && predictedRssi >= MINIMAL_RSSI) {
                return new ActionDecision(ACTION_HANDOVER, next, "P2_NODE_STRESS");
            }
        }

        return new ActionDecision(ACTION_NONE, curr, "KEEP_CURR");
    }

    /**
    * Finds the first feasible edge computing node from {@code nodeList} that can offload {@code task} under {@code architecture} and does
    * not match {@code excludeKey}. If no feasible candidate is found, delegates to {@code pickAnyOtherNodeFallback(String)}
    *
    * @param task the Task to be offloaded
    * @param architecture the simulation architecture layers array
    * @param excludeKey the node key to exclude
    * @return a feasible candidate computing node or a fallback node or null if none is available
    */
    private ComputingNode findCandidateGnb(Task task, String[] architecture, String excludeKey) {
        for (ComputingNode candidate : nodeList) {
            if (candidate == null || !offloadingIsPossible(task, candidate, architecture)) {
                continue;
            }
            String candKey = nodeKey(candidate);
            if (excludeKey == null || !Objects.equals(excludeKey, candKey)) {
                return candidate;
            }
        }
        return pickAnyOtherNodeFallback(excludeKey);
    }
    /**
    * Selects the first non-null {@link ComputingNode} in nodeList whose key
    * does not match excluded key
    *
    * @param excludeKey the node key to skip, or null to allow any node
    * @return the first matching non-excluded {@link ComputingNode} or {@code null} if no suitable node exists in {@code nodeList}
    */
    private ComputingNode pickAnyOtherNodeFallback(String excludeKey) {
        for (ComputingNode candidate : nodeList) {
            if (candidate == null) {
                continue;
            }
            String candKey = nodeKey(candidate);
            if (excludeKey != null && Objects.equals(excludeKey, candKey)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /**
    * Creates a consistent string identifier for a {@link ComputingNode} falling back to {@code "node-<id>"} when unnamed.
    *
    * @param node the {@link ComputingNode} whose identifier key is requested
    * @return the configured node name
    */
    private String nodeKey(ComputingNode node) {
        if (node == null) {
            return null;
        }
        String name = node.getName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return "node-" + node.getId();
    }
    /**
     * Evaluates whether a {@link ComputingNode} is under stress based on its current
     * resource usage against {@code NODE_STRESS_THRESHOLD}
     *
     * @param node representing the computing node to evaluate
     * @return {@code true} if the node is not null and resource usage is greater than or equal
     * to {@code NODE_STRESS_THRESHOLD}; {@code false} otherwise
     */
    private boolean isNodeStressed(ComputingNode node) {
        if (node == null) {
            return false;
        }
        double cpu = Math.max(0.0, node.getCurrentCpuUtilization());
        double ramRatio = 0.0;
        if (node.getRamCapacity() > 0) {
            ramRatio = Math.max(0.0, (node.getRamCapacity() - node.getAvailableRam()) / node.getRamCapacity());
        }
        return Math.max(cpu, ramRatio) >= NODE_STRESS_THR;
    }

    /**
    * Evaluates whether an edge computing node is under stress based on its current
    * cpu usage against {@code GNB_STRESS_THRESHOLD}
    *
    * @param gnb representing the edge node to evaluate
    * @return {@code true} if the node is not null and cpu usage is greater than or equal
    * to {@code GNB_STRESS_THRESHOLD}; {@code false} otherwise
    */
    private boolean isGnbStressed(ComputingNode gnb) {
        if (gnb == null) {
            return false;
        }
        double cpu = Math.max(0.0, gnb.getCurrentCpuUtilization());
        return cpu >= GNB_STRESS_THR;
    }

    /**
    * Estimates the RSSI between the ue and edge node using linear regression function.
    *
    * @param ue the user equipment
    * @param gnb the candidate edge node
    * @return the estimated RSSI in dBm
    */
    private double estimateRssi(ComputingNode ue, ComputingNode gnb) {
        double dist = distanceMeters(ue, gnb);
        return -36.16 - (0.7378 * dist);
    }

    /**
    * Formats a computing nodes current mobility Location as a (x, y) coordinate
    * or returns (?, ?) if the node, its mobility model or its location data is missing.
    *
    * @param node the computing node whose current location should be formatted
    * @return formatted coordinates (x, y) or (?, ?) when unavailable */
    private String formatLocation(ComputingNode node) {
        if (node == null || node.getMobilityModel() == null) {
            return "(?, ?)";
        }
        Location loc = node.getMobilityModel().getCurrentLocation();
        if (loc == null) {
            return "(?, ?)";
        }
        return String.format("(%.1f, %.1f)", loc.getXPos(), loc.getYPos());
    }

    /**
    * Looks up a computing node in {@code nodeList} whose resolved key matches key.
    *
    * @param key the node key to search for
    * @return the matching node or null if key is null or no matching node is found
    */
    private ComputingNode findNodeByKey(String key) {
        if (key == null) {
            return null;
        }
        for (ComputingNode node : nodeList) {
            if (node != null && key.equals(nodeKey(node))) {
                return node;
            }
        }
        return null;
    }
    /**
    * Computes the 2D Euclidean distance (in meters) between two {@link ComputingNode}.
    *
    * @param a the first {@link ComputingNode}
    * @param b the second {@link ComputingNode}
    * @return Euclidean distance between a and b or 0.0 if location data is missing
    */
    private double distanceMeters(ComputingNode a, ComputingNode b) {
        if (a == null || b == null || a.getMobilityModel() == null || b.getMobilityModel() == null) {
            return 0.0;
        }
        Location locA = a.getMobilityModel().getCurrentLocation();
        Location locB = b.getMobilityModel().getCurrentLocation();
        if (locA == null || locB == null) {
            return 0.0;
        }
        return Math.hypot(locA.getXPos() - locB.getXPos(), locA.getYPos() - locB.getYPos());
    }


    @Override
    public void resultsReturned(Task task) {
        if (task == null || task.getEdgeDevice() == null || simulationManager == null
                || simulationManager.getSimulation() == null) {
            return;
        }

        nodeByTaskId.remove(task.getId());
        ComputingNode ue = task.getEdgeDevice();
        long ueId = ue.getId();
        UeState st = state_ues.get(ueId);

        double now = simulationManager.getSimulation().clock();
        if (st == null) {
            return;
        }

        ComputingNode curr = findNodeByKey(st.current_node);
        if (curr != null) {
            double rssi = estimateRssi(ue, curr);
            System.out.printf(
                    "[RET t=%.2f ue=%d pos=%s curr=%s dCurr=%.1fm rssi=%.1f hoTotal=%d]%n",
                    now,
                    ueId,
                    formatLocation(ue),
                    nodeKey(curr),
                    distanceMeters(ue, curr),
                    rssi,
                    handoverCount);
            st.last_log_time = now;
        }
    }

    @Override
    protected void processEvent(Event e) {

    }
}