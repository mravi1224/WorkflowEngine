package com.engine.engine_server.worker;

import com.engine.engine_server.engine.TaskStatus;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
@Profile("!api")
public class TaskClaimRepository {
    public record ClaimedTask(
            UUID taskId,
            UUID runId,
            String stepKey,
            String handler,
            int attempt,
            String leaseOwner) {
    }

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public TaskClaimRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Participates in the caller's surrounding TransactionTemplate transaction.
     * It neither starts nor commits a transaction.
     */
    public Optional<ClaimedTask> claimNext(String workerId, int leaseSeconds) {
        String sql = """
                update task_run
                set status = :running,
                    lease_owner = :worker,
                    lease_until = now() + make_interval(secs => :leaseSeconds),
                    started_at = now(),
                    attempt = attempt + 1
                where id = (
                  select id from task_run
                  where status = :ready and next_run_at <= now()
                  order by next_run_at, id
                  for update skip locked
                  limit 1
                )
                returning id, run_id, step_key, handler, attempt, lease_owner
                """;
        Map<String, Object> parameters = Map.of(
                "ready", TaskStatus.READY.name(),
                "running", TaskStatus.RUNNING.name(),
                "worker", workerId,
                "leaseSeconds", (double) leaseSeconds);
        return jdbcTemplate.query(sql, parameters, resultSet -> {
            if (!resultSet.next()) {
                return Optional.empty();
            }
            return Optional.of(new ClaimedTask(
                    resultSet.getObject("id", UUID.class),
                    resultSet.getObject("run_id", UUID.class),
                    resultSet.getString("step_key"),
                    resultSet.getString("handler"),
                    resultSet.getInt("attempt"),
                    resultSet.getString("lease_owner")));
        });
    }

    public Optional<Instant> scheduleRetry(UUID taskId, String errorMessage, long delayMillis) {
        String sql = """
                update task_run
                set status = :ready,
                    next_run_at = now() + make_interval(secs => :delaySeconds),
                    lease_owner = null,
                    lease_until = null,
                    started_at = null,
                    last_error = :error
                where id = :id
                returning next_run_at
                """;
        Map<String, Object> parameters = Map.of(
                "ready", TaskStatus.READY.name(),
                "delaySeconds", delayMillis / 1000.0,
                "error", errorMessage,
                "id", taskId);
        return jdbcTemplate.query(sql, parameters, resultSet -> {
            if (!resultSet.next()) {
                return Optional.empty();
            }
            Timestamp timestamp = resultSet.getTimestamp("next_run_at");
            return Optional.of(timestamp.toInstant());
        });
    }

    public boolean renewLease(UUID taskId, String leaseOwner, int attempt, int leaseSeconds) {
        String sql = """
                update task_run
                set lease_until = now() + make_interval(secs => :leaseSeconds)
                where id = :id and status = :running
                  and lease_owner = :owner and attempt = :attempt
                  and now() < started_at + make_interval(secs => timeout_seconds)
                """;
        Map<String, Object> parameters = Map.of(
                "id", taskId,
                "running", TaskStatus.RUNNING.name(),
                "owner", leaseOwner,
                "attempt", attempt,
                "leaseSeconds", (double) leaseSeconds);
        return jdbcTemplate.update(sql, parameters) == 1;
    }
}
