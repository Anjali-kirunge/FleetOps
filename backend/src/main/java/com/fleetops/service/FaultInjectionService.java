package com.fleetops.service;

import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runtime fault-injection state used for live reliability demonstrations and deterministic integration testing.
 * Allows simulating notification service outages, transient event-processing failures, and slow workers.
 */
@Service
public class FaultInjectionService {

    private final AtomicBoolean notificationServiceAvailable = new AtomicBoolean(true);
    private final AtomicInteger injectNextEventFailures = new AtomicInteger(0);
    private final AtomicLong simulatedProcessingDelayMs = new AtomicLong(0);

    public boolean isNotificationServiceAvailable() {
        return notificationServiceAvailable.get();
    }

    public void setNotificationServiceAvailable(boolean available) {
        notificationServiceAvailable.set(available);
    }

    public int getInjectNextEventFailuresRemaining() {
        return injectNextEventFailures.get();
    }

    public void setInjectNextEventFailures(int count) {
        injectNextEventFailures.set(Math.max(0, count));
    }

    public boolean consumeEventFailureInjection() {
        while (true) {
            int current = injectNextEventFailures.get();
            if (current <= 0) return false;
            if (injectNextEventFailures.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }

    public long getSimulatedProcessingDelayMs() {
        return simulatedProcessingDelayMs.get();
    }

    public void setSimulatedProcessingDelayMs(long delayMs) {
        simulatedProcessingDelayMs.set(Math.max(0, Math.min(delayMs, 5000)));
    }

    public void resetAll() {
        notificationServiceAvailable.set(true);
        injectNextEventFailures.set(0);
        simulatedProcessingDelayMs.set(0);
    }
}
