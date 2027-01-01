package com.fleetops.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "fleetops")
public class FleetOpsProperties {

    private Worker worker = new Worker();
    private HealthMonitor healthMonitor = new HealthMonitor();
    private Notifications notifications = new Notifications();
    private Ingestion ingestion = new Ingestion();
    private Cors cors = new Cors();
    private Seed seed = new Seed();

    public Worker getWorker() { return worker; }
    public void setWorker(Worker worker) { this.worker = worker; }

    public HealthMonitor getHealthMonitor() { return healthMonitor; }
    public void setHealthMonitor(HealthMonitor healthMonitor) { this.healthMonitor = healthMonitor; }

    public Notifications getNotifications() { return notifications; }
    public void setNotifications(Notifications notifications) { this.notifications = notifications; }

    public Ingestion getIngestion() { return ingestion; }
    public void setIngestion(Ingestion ingestion) { this.ingestion = ingestion; }

    public Cors getCors() { return cors; }
    public void setCors(Cors cors) { this.cors = cors; }

    public Seed getSeed() { return seed; }
    public void setSeed(Seed seed) { this.seed = seed; }

    public static class Worker {
        private boolean enabled = true;
        private String id = "worker-1";
        private long pollIntervalMs = 1000;
        private int batchSize = 50;
        private int maxRetries = 3;
        private int baseBackoffSeconds = 2;
        private int staleLockSeconds = 30;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public long getPollIntervalMs() { return pollIntervalMs; }
        public void setPollIntervalMs(long pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }
        public int getBatchSize() { return batchSize; }
        public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
        public int getBaseBackoffSeconds() { return baseBackoffSeconds; }
        public void setBaseBackoffSeconds(int baseBackoffSeconds) { this.baseBackoffSeconds = baseBackoffSeconds; }
        public int getStaleLockSeconds() { return staleLockSeconds; }
        public void setStaleLockSeconds(int staleLockSeconds) { this.staleLockSeconds = staleLockSeconds; }
    }

    public static class HealthMonitor {
        private boolean enabled = true;
        private long intervalMs = 5000;
        private int defaultOfflineThresholdSeconds = 45;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public long getIntervalMs() { return intervalMs; }
        public void setIntervalMs(long intervalMs) { this.intervalMs = intervalMs; }
        public int getDefaultOfflineThresholdSeconds() { return defaultOfflineThresholdSeconds; }
        public void setDefaultOfflineThresholdSeconds(int defaultOfflineThresholdSeconds) { this.defaultOfflineThresholdSeconds = defaultOfflineThresholdSeconds; }
    }

    public static class Notifications {
        private boolean enabled = true;
        private long intervalMs = 3000;
        private int batchSize = 25;
        private int maxAttempts = 4;
        private int baseBackoffSeconds = 2;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public long getIntervalMs() { return intervalMs; }
        public void setIntervalMs(long intervalMs) { this.intervalMs = intervalMs; }
        public int getBatchSize() { return batchSize; }
        public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public int getBaseBackoffSeconds() { return baseBackoffSeconds; }
        public void setBaseBackoffSeconds(int baseBackoffSeconds) { this.baseBackoffSeconds = baseBackoffSeconds; }
    }

    public static class Ingestion {
        private int maxPendingEvents = 2000;
        private int maxBatchSize = 500;
        private boolean autoRegisterDevices = true;

        public int getMaxPendingEvents() { return maxPendingEvents; }
        public void setMaxPendingEvents(int maxPendingEvents) { this.maxPendingEvents = maxPendingEvents; }
        public int getMaxBatchSize() { return maxBatchSize; }
        public void setMaxBatchSize(int maxBatchSize) { this.maxBatchSize = maxBatchSize; }
        public boolean isAutoRegisterDevices() { return autoRegisterDevices; }
        public void setAutoRegisterDevices(boolean autoRegisterDevices) { this.autoRegisterDevices = autoRegisterDevices; }
    }

    public static class Cors {
        private List<String> allowedOrigins = List.of("http://localhost:5173", "http://127.0.0.1:5173");

        public List<String> getAllowedOrigins() { return allowedOrigins; }
        public void setAllowedOrigins(List<String> allowedOrigins) { this.allowedOrigins = allowedOrigins; }
    }

    public static class Seed {
        private boolean enabled = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }
}
