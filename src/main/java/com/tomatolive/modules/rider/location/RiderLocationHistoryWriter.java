package com.tomatolive.modules.rider.location;

import com.tomatolive.modules.rider.config.RiderLocationProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Bounded, non-blocking buffer that batches GPS pings into PostgreSQL asynchronously
 * so live location ingestion never blocks on synchronous database writes.
 */
@Component
public class RiderLocationHistoryWriter {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationHistoryWriter.class);
    private static final String BATCH_INSERT_SQL = """
            INSERT INTO rider_location_history (
                id, rider_id, latitude, longitude, accuracy_meters, speed_mps, heading_degrees, recorded_at, ingested_at
            )
            VALUES (
                ?, ?, ?, ?, ?, ?, ?, ?, ?
            )
            """;

    private final ArrayBlockingQueue<LocationPingRecord> queue;
    private final int batchSize;
    private final JdbcTemplate jdbcTemplate;
    private final Counter flushedCounter;
    private final Counter droppedCounter;

    public RiderLocationHistoryWriter(
            RiderLocationProperties properties,
            JdbcTemplate jdbcTemplate,
            MeterRegistry meterRegistry) {
        this.queue = new ArrayBlockingQueue<>(properties.batch().queueCapacity());
        this.batchSize = properties.batch().batchSize();
        this.jdbcTemplate = jdbcTemplate;
        this.flushedCounter = Counter.builder("tomato.rider.location.history.flushed")
                .description("Total rider location history records persisted in PostgreSQL batches")
                .register(meterRegistry);
        this.droppedCounter = Counter.builder("tomato.rider.location.history.dropped")
                .description("Rider location history records dropped due to full async buffer")
                .register(meterRegistry);
        Gauge.builder("tomato.rider.location.history.queue.size", queue, ArrayBlockingQueue::size)
                .description("Current buffered rider location history records awaiting batch flush")
                .register(meterRegistry);
    }

    public boolean enqueue(LocationPingRecord record) {
        boolean offered = queue.offer(record);
        if (!offered) {
            droppedCounter.increment();
        }
        return offered;
    }

    public int pendingCount() {
        return queue.size();
    }

    @Scheduled(fixedDelayString = "${app.rider-location.batch.flush-interval-ms:2000}")
    public int flushBatch() {
        if (queue.isEmpty()) {
            return 0;
        }
        List<LocationPingRecord> batch = new ArrayList<>(batchSize);
        queue.drainTo(batch, batchSize);
        if (batch.isEmpty()) {
            return 0;
        }

        try {
            jdbcTemplate.batchUpdate(BATCH_INSERT_SQL, batch, batch.size(), (ps, entry) -> {
                ps.setObject(1, entry.id());
                ps.setObject(2, entry.riderId());
                ps.setDouble(3, entry.latitude());
                ps.setDouble(4, entry.longitude());
                ps.setBigDecimal(5, entry.accuracyMeters());
                ps.setBigDecimal(6, entry.speedMps());
                ps.setBigDecimal(7, entry.headingDegrees());
                ps.setTimestamp(8, Timestamp.from(entry.recordedAt()));
                ps.setTimestamp(9, Timestamp.from(entry.ingestedAt()));
            });
            flushedCounter.increment(batch.size());
            return batch.size();
        } catch (DataAccessException ex) {
            log.warn("Failed to flush batch of {} rider location history records; re-queueing", batch.size(), ex);
            for (LocationPingRecord entry : batch) {
                if (!queue.offer(entry)) {
                    droppedCounter.increment();
                }
            }
            return 0;
        }
    }

    @PreDestroy
    public void drainOnShutdown() {
        int remaining;
        do {
            remaining = flushBatch();
        } while (remaining > 0 && !queue.isEmpty());
    }
}
