package com.dlz.db.model;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class BatchResult {
    private final int totalItems;
    private final int batchSize;
    private final int batchCount;
    private final int completedBatches;
    private final long knownAffectedRows;
    private final int unknownAffectedRows;
    private final List<Integer> failedPositions;
    private final List<Integer> failedBatchStarts;
    private final BatchStatus status;
    private final Throwable cause;

    private BatchResult(int totalItems, int batchSize, int batchCount, int completedBatches,
                        long knownAffectedRows, int unknownAffectedRows,
                        List<Integer> failedPositions, List<Integer> failedBatchStarts, BatchStatus status, Throwable cause) {
        if (totalItems < 0 || batchSize < 1 || batchCount < 0 || completedBatches < 0
                || unknownAffectedRows < 0 || knownAffectedRows < 0) {
            throw new IllegalArgumentException("invalid batch result values");
        }
        if (failedPositions == null || status == null) {
            throw new IllegalArgumentException("failedPositions and status must not be null");
        }
        this.totalItems = totalItems;
        this.batchSize = batchSize;
        this.batchCount = batchCount;
        this.completedBatches = completedBatches;
        this.knownAffectedRows = knownAffectedRows;
        this.unknownAffectedRows = unknownAffectedRows;
        this.failedPositions = Collections.unmodifiableList(new ArrayList<>(failedPositions));
        this.failedBatchStarts = Collections.unmodifiableList(new ArrayList<>(failedBatchStarts));
        this.status = status;
        this.cause = cause;
    }

    public static BatchResult of(int totalItems, int batchSize, int batchCount, int completedBatches,
                                 long knownAffectedRows, int unknownAffectedRows,
                                 List<Integer> failedPositions, BatchStatus status, Throwable cause) {
        return new BatchResult(totalItems, batchSize, batchCount, completedBatches,
                knownAffectedRows, unknownAffectedRows, failedPositions, Collections.emptyList(), status, cause);
    }

    public static Builder builder(int totalItems, int batchSize) {
        return new Builder(totalItems, batchSize);
    }

    public int totalItems() { return totalItems; }
    public int batchSize() { return batchSize; }
    public int batchCount() { return batchCount; }
    public int completedBatches() { return completedBatches; }
    public long knownAffectedRows() { return knownAffectedRows; }
    public int unknownAffectedRows() { return unknownAffectedRows; }
    /** JDBC 能确定的失败数据下标（从零开始）；无法确定时为空。 */
    public List<Integer> failedPositions() { return failedPositions; }
    /** 发生失败的批次起始下标，不代表该批次第一条一定失败。 */
    public List<Integer> failedBatchStarts() { return failedBatchStarts; }
    /** 在事务回调内调用，让失败通过异常触发回滚。 */
    public BatchResult throwIfFailed() {
        if (!isSuccess()) throw new com.dlz.db.exception.BatchException("批量执行失败：" + status, cause);
        return this;
    }
    public BatchStatus status() { return status; }
    public Throwable cause() { return cause; }
    public boolean isSuccess() { return status == BatchStatus.SUCCESS; }

    public static final class Builder {
        private final int totalItems, batchSize, batchCount;
        private int completedBatches, successfulItems;
        private long knownAffectedRows;
        private int unknownAffectedRows;
        private final List<Integer> failedPositions = new ArrayList<>();
        private final List<Integer> failedBatchStarts = new ArrayList<>();
        private Throwable cause;

        private Builder(int totalItems, int batchSize) {
            if (totalItems < 0 || batchSize < 1) throw new IllegalArgumentException("invalid batch values");
            this.totalItems = totalItems; this.batchSize = batchSize;
            this.batchCount = totalItems == 0 ? 0 : (totalItems - 1) / batchSize + 1;
        }
        private void recordCounts(int start, long[] counts) {
            if (counts == null) return;
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] == Statement.EXECUTE_FAILED) {
                    failedPositions.add(start + i);
                    markFailedBatch(start);
                } else if (counts[i] == Statement.SUCCESS_NO_INFO) {
                    unknownAffectedRows++; successfulItems++;
                } else if (counts[i] >= 0) {
                    knownAffectedRows += counts[i]; successfulItems++;
                }
            }
        }
        private void markFailedBatch(int start) {
            if (!failedBatchStarts.contains(start)) failedBatchStarts.add(start);
        }
        public Builder completed(int start, int[] counts) {
            if (counts != null) recordCounts(start, java.util.Arrays.stream(counts).asLongStream().toArray());
            completedBatches++;
            return this;
        }
        public Builder failed(int start, Throwable cause) {
            if (cause instanceof Error) throw (Error) cause;
            markFailedBatch(start);
            this.cause = cause;
            // 执行器可能包装 JDBC 异常，沿 cause 查找驱动提供的部分完成结果。
            java.util.Set<Throwable> seen = Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
            for (Throwable error = cause; error != null && seen.add(error); error = error.getCause()) {
                if (error instanceof java.sql.BatchUpdateException) {
                    long[] counts = ((java.sql.BatchUpdateException) error).getLargeUpdateCounts();
                    recordCounts(start, counts);
                    int expected = Math.min(batchSize, totalItems - start);
                    // 驱动遇错停止时，只返回此前完成的命令；下一条才是失败位置。
                    if (counts != null && counts.length < expected
                            && java.util.Arrays.stream(counts).noneMatch(n -> n == Statement.EXECUTE_FAILED)) {
                        failedPositions.add(start + counts.length);
                    }
                    break;
                }
            }
            return this;
        }
        public boolean hasFailure() { return !failedBatchStarts.isEmpty(); }
        public BatchResult build() {
            BatchStatus status = !hasFailure() ? BatchStatus.SUCCESS
                    : successfulItems > 0 || completedBatches > 0 ? BatchStatus.PARTIAL_FAILURE : BatchStatus.FAILURE;
            return new BatchResult(totalItems, batchSize, batchCount, completedBatches,
                    knownAffectedRows, unknownAffectedRows, failedPositions, failedBatchStarts, status, cause);
        }
    }
}