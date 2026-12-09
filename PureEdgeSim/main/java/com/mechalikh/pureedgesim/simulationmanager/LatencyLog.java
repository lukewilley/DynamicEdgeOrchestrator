package com.mechalikh.pureedgesim.simulationmanager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.mechalikh.pureedgesim.taskgenerator.Task;

/**
 * This subclass of SimLog collects and logs latency metrics.
 *
 * Collects the metrics of one simulation, prints the text report, and writes the
 * CSV and log files. A {@code LatencyLog} is created per simulation run; in parallel
 * mode each worker gets its own instance and therefore its own CSV file.
 *
 * @author Luke Willey
 *
 */

public class LatencyLog extends SimLog {

    private String lastLatencyCsvSuffix = ",0,0,0";

    /**
     * Creates a logger including latency metrics for one simulation.
     *
     *
     * @param startTime       timestamp shared by the files of the campaign.
     * @param isFirstIteration true for the first simulation of the campaign; the
     *                         CSV header is written in that case.
     */
    public LatencyLog(String startTime, boolean isFirstIteration) {
        super(startTime, isFirstIteration);
        System.out.println("USING LATENCY LOGGER:");

        if (isFirstIteration && !resultsList.isEmpty()) {
            String updatedHeader = resultsList.get(0)
                    + ",Total end-to-end latency (s),Average end-to-end latency (s),P95 end-to-end latency (s),P99 end-to-end latency (s),Max end-to-end Latency (s)";
            resultsList.set(0, updatedHeader);
        }
    }

    /*
     * Adds latency metrics to the iteration results.
     *
     * @param finishedTasks tasks whose results were returned during the scenario.
     */
    @Override
    public void showIterationResults(List<Task> finishedTasks) {
        List<Double> latencies = new ArrayList<>();
        double totalLatency = 0.0;

        if (finishedTasks != null) {
            for (Task task : finishedTasks) {
                if (task.getFailureReason() == null) {
                    double delay = task.getTotalDelay();
                    latencies.add(delay);
                    totalLatency += delay;
                }
            }
        }

        double avgLatency = latencies.isEmpty() ? 0.0 : totalLatency / latencies.size();
        double p95Latency = computePercentile(latencies, 95.0);
        double p99Latency = computePercentile(latencies, 99.0);
        double maxLatency = latencies.isEmpty() ? 0.0 : Collections.max(latencies);
        lastLatencyCsvSuffix = "," + decimalFormat.format(totalLatency)
                + "," + decimalFormat.format(avgLatency)
                + "," + decimalFormat.format(p95Latency)
                + "," + decimalFormat.format(p99Latency)
                + "," + decimalFormat.format(maxLatency);

        appendLatencyToLastRow();

        super.showIterationResults(finishedTasks);

        System.out.printf("Total end-to-end latency                                              :%20s seconds%n",
                decimalFormat.format(totalLatency));
        System.out.printf("Average end-to-end latency                                            :%20s seconds%n",
                decimalFormat.format(avgLatency));
        System.out.printf("P95 end-to-end latency                                                :%20s seconds%n",
                decimalFormat.format(p95Latency));
        System.out.printf("P99 end-to-end latency                                                :%20s seconds%n",
                decimalFormat.format(p99Latency));
        System.out.printf("Max end-to-end latency                                                :%20s seconds%n",
                decimalFormat.format(maxLatency));
    }

    /*
     * Appends latency to last row before saving log.
     */
    @Override
    public void saveLog() {
        appendLatencyToLastRow();
        super.saveLog();
    }

    /*
     * Appends latency results to the last row of csv.
     */
    private void appendLatencyToLastRow() {
        if (resultsList.isEmpty()) {
            return;
        }
        int lastIdx = resultsList.size() - 1;
        String currentRow = resultsList.get(lastIdx);

        // Do not append latency values to the CSV header row
        if (currentRow.startsWith("Orchestration architecture,Orchestration algorithm")) {
            return;
        }

        if (!currentRow.endsWith(lastLatencyCsvSuffix)) {
            resultsList.set(lastIdx, currentRow + lastLatencyCsvSuffix);
        }
    }

    /*
     * Computes the percentile (at 95%) for p95 latency.
     *
     * @param values is the list of latencies.
     * @param percentile is the percentile we are calculating for (95.0).
     */
    private double computePercentile(List<Double> values, double percentile) {
        if (values == null || values.isEmpty()) {
            return 0.0;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil((percentile / 100.0) * sorted.size()) - 1;
        index = Math.max(0, Math.min(index, sorted.size() - 1));
        return sorted.get(index);
    }
}