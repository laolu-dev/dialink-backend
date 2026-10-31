package com.tmdc.dialink.crypto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Second half of a PHI key rotation (OPEN_QUESTIONS #4, docs/SECURITY.md): moves every stored
 * value written with a retired key ({@code PHI_PREVIOUS_KEYS}) to the current key. Values
 * already on the current key are left alone, so runs are idempotent and resume where the
 * last one stopped. With no retired keys configured it does nothing.
 * <p>
 * Each batch is its own transaction running as {@code dialink.role = 'SYSTEM'}, which the
 * V13 policies let past RLS and which keeps {@code updated_at} unchanged. Rows are locked
 * with {@code SKIP LOCKED}, so several instances can run it at once without double work,
 * and a user's concurrent write simply re-encrypts with the current key itself.
 * Nothing logged here contains PHI: only table and column names, row ids and counts.
 */
@Service
public class PhiReencryption {

    private static final Logger log = LoggerFactory.getLogger(PhiReencryption.class);

    static final int BATCH_SIZE = 100;
    private static final String SYSTEM_CONTEXT = "select set_config('dialink.role', 'SYSTEM', true)";
    private static final UUID FIRST_ID = new UUID(0L, 0L);

    /** Every encrypted column. Names are fixed here and never come from input. */
    static final List<EncryptedColumn> COLUMNS = List.of(
            new EncryptedColumn("patient_profiles", "id", "date_of_birth"),
            new EncryptedColumn("patient_profiles", "id", "address_encrypted"),
            new EncryptedColumn("patient_profiles", "id", "emergency_contact"),
            new EncryptedColumn("appointments", "id", "reason"),
            new EncryptedColumn("mfa_credentials", "user_id", "secret"),
            new EncryptedColumn("email_outbox", "id", "body"));

    record EncryptedColumn(String table, String idColumn, String column) {
    }

    /** Outcome of one run: values moved, values still on a retired key, and values that failed. */
    public record Result(int reencrypted, long remaining, int failed) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final PhiCipher cipher;
    private final KeyProvider keys;

    public PhiReencryption(JdbcTemplate jdbc, PlatformTransactionManager transactions, PhiCipher cipher, KeyProvider keys) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.cipher = cipher;
        this.keys = keys;
    }

    /** Runs one pass; empty when no key is retired (the normal state between rotations). */
    public Optional<Result> run() {
        String retired = keys.versions().stream()
                .filter(version -> version != keys.currentVersion())
                .map(String::valueOf)
                .collect(Collectors.joining(","));
        if (retired.isEmpty()) {
            return Optional.empty();
        }
        int reencrypted = 0;
        int failed = 0;
        long remaining = 0;
        for (EncryptedColumn column : COLUMNS) {
            UUID after = FIRST_ID;
            Batch batch;
            do {
                UUID from = after;
                batch = transaction.execute(status -> reencryptBatch(column, retired, from));
                reencrypted += batch.reencrypted();
                failed += batch.failed();
                after = batch.lastId();
            } while (batch.rows() == BATCH_SIZE);
            remaining += transaction.execute(status -> countRemaining(column, retired));
        }
        return Optional.of(new Result(reencrypted, remaining, failed));
    }

    private Batch reencryptBatch(EncryptedColumn c, String retired, UUID after) {
        jdbc.queryForObject(SYSTEM_CONTEXT, String.class);
        List<Row> rows = jdbc.query(
                "SELECT " + c.idColumn() + ", " + c.column() + " FROM " + c.table()
                        + " WHERE " + c.column() + " IS NOT NULL AND get_byte(" + c.column() + ", 0) IN (" + retired + ")"
                        + " AND " + c.idColumn() + " > ? ORDER BY " + c.idColumn()
                        + " LIMIT " + BATCH_SIZE + " FOR UPDATE SKIP LOCKED",
                (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getBytes(2)), after);
        int reencrypted = 0;
        int failed = 0;
        for (Row row : rows) {
            byte[] value;
            try {
                value = cipher.reencrypt(row.value());
            } catch (IllegalStateException e) {
                // Wrong key or damaged value: leave it for a person to look at, keep going.
                failed++;
                log.warn("Could not re-encrypt {}.{} of row {}", c.table(), c.column(), row.id());
                continue;
            }
            jdbc.update("UPDATE " + c.table() + " SET " + c.column() + " = ? WHERE " + c.idColumn() + " = ?",
                    value, row.id());
            reencrypted++;
        }
        UUID lastId = rows.isEmpty() ? after : rows.getLast().id();
        return new Batch(rows.size(), reencrypted, failed, lastId);
    }

    private long countRemaining(EncryptedColumn c, String retired) {
        jdbc.queryForObject(SYSTEM_CONTEXT, String.class);
        Long count = jdbc.queryForObject("SELECT count(*) FROM " + c.table() + " WHERE " + c.column()
                + " IS NOT NULL AND get_byte(" + c.column() + ", 0) IN (" + retired + ")", Long.class);
        return count == null ? 0 : count;
    }

    private record Row(UUID id, byte[] value) {
    }

    private record Batch(int rows, int reencrypted, int failed, UUID lastId) {
    }
}
