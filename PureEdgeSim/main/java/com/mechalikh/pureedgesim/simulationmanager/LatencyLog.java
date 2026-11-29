package com.mechalikh.pureedgesim.simulationmanager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.mechalikh.pureedgesim.taskgenerator.Task;

public class LatencyLog extends SimLog {

    private String lastLatencyCsvSuffix = ",0,0,0";

    public LatencyLog(String startTime, boolean isFirstIteration) {
        super(startTime, isFirstIteration);
        System.out.println("USING LATENCY LOGGER:");

        if (isFirstIteration && !resultsList.isEmpty()) {
            String updatedHeader = resultsList.get(0)
                    + ",Total end-to-end latency (s),Average end-to-end latency (s),P95 end-to-end latency (s)";
            resultsList.set(0, updatedHeader);
        }
    }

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

        lastLatencyCsvSuffix = "," + decimalFormat.format(totalLatency)
                + "," + decimalFormat.format(avgLatency)
                + "," + decimalFormat.format(p95Latency);

        appendLatencyToLastRow();

        super.showIterationResults(finishedTasks);

        System.out.printf("Total end-to-end latency                                              :%20s seconds%n",
                decimalFormat.format(totalLatency));
        System.out.printf("Average end-to-end latency                                            :%20s seconds%n",
                decimalFormat.format(avgLatency));
        System.out.printf("P95 end-to-end latency                                                :%20s seconds%n",
                decimalFormat.format(p95Latency));
    }

    @Override
    public void saveLog() {
        appendLatencyToLastRow();
        super.saveLog();
    }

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