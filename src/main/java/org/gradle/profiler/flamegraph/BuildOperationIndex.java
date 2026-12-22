package org.gradle.profiler.flamegraph;

import org.openjdk.jmc.common.IMCThread;
import org.openjdk.jmc.common.item.IAccessorKey;
import org.openjdk.jmc.common.item.IItem;
import org.openjdk.jmc.common.item.IItemCollection;
import org.openjdk.jmc.common.item.IItemIterable;
import org.openjdk.jmc.common.item.IMemberAccessor;
import org.openjdk.jmc.common.item.IType;
import org.openjdk.jmc.common.item.ItemFilters;
import org.openjdk.jmc.common.item.ItemToolkit;
import org.openjdk.jmc.common.unit.IQuantity;
import org.openjdk.jmc.common.unit.UnitLookup;
import org.openjdk.jmc.flightrecorder.JfrAttributes;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Build operations recorded as JFR events by Gradle 9.7+ (enabled with {@code -Dorg.gradle.internal.operations.jfr=true}),
 * indexed by thread and time, so that each sample can be attributed to the build operation it was taken in.
 */
class BuildOperationIndex {
    static final String EVENT_TYPE = "org.gradle.internal.operations.BuildOperation";

    private final Map<Long, Operation> operationsById = new HashMap<>();
    private final Map<Long, ThreadOperations> operationsByThread = new HashMap<>();

    static BuildOperationIndex of(IItemCollection recording) {
        BuildOperationIndex index = new BuildOperationIndex();
        Map<Long, List<Operation>> byThread = new HashMap<>();
        for (IItemIterable events : recording.apply(ItemFilters.type(EVENT_TYPE))) {
            IType<IItem> type = events.getType();
            IMemberAccessor<Object, IItem> id = fieldAccessor(type, "operationId");
            IMemberAccessor<Object, IItem> parentId = fieldAccessor(type, "parentId");
            IMemberAccessor<Object, IItem> displayName = fieldAccessor(type, "displayName");
            // Only recorded by Gradle versions newer than 9.7
            IMemberAccessor<Object, IItem> applicationId = fieldAccessor(type, "applicationId");
            IMemberAccessor<IQuantity, IItem> start = JfrAttributes.START_TIME.getAccessor(type);
            IMemberAccessor<IQuantity, IItem> end = JfrAttributes.END_TIME.getAccessor(type);
            IMemberAccessor<IMCThread, IItem> thread = JfrAttributes.EVENT_THREAD.getAccessor(type);
            if (id == null || parentId == null || displayName == null || start == null || end == null || thread == null) {
                continue;
            }
            for (IItem event : events) {
                IMCThread eventThread = thread.getMember(event);
                if (eventThread == null || eventThread.getThreadId() == null) {
                    continue;
                }
                Operation operation = new Operation(
                    toLong(id.getMember(event)),
                    toLong(parentId.getMember(event)),
                    applicationId == null ? 0 : toLong(applicationId.getMember(event)),
                    String.valueOf(displayName.getMember(event)),
                    toEpochNanos(start.getMember(event)),
                    toEpochNanos(end.getMember(event))
                );
                index.operationsById.put(operation.id, operation);
                byThread.computeIfAbsent(eventThread.getThreadId(), k -> new ArrayList<>()).add(operation);
            }
        }
        byThread.forEach((threadId, operations) -> index.operationsByThread.put(threadId, new ThreadOperations(operations)));
        index.nameOwnedOperations();
        return index;
    }

    /**
     * Callbacks and listeners carry the application id of the plugin or script that registered them.
     * The plugin or script application itself carries the same id and starts before anything it registers,
     * so the earliest operation with a given id is the owner.
     */
    private void nameOwnedOperations() {
        Map<Long, Operation> owners = new HashMap<>();
        for (Operation operation : operationsById.values()) {
            if (operation.applicationId != 0) {
                owners.merge(operation.applicationId, operation, (a, b) -> a.start <= b.start ? a : b);
            }
        }
        for (Operation operation : operationsById.values()) {
            Operation owner = owners.get(operation.applicationId);
            if (owner != null && owner != operation) {
                operation.displayName = operation.displayName + " [" + owner.displayName + "]";
            }
        }
    }

    boolean isEmpty() {
        return operationsById.isEmpty();
    }

    /**
     * Returns the display names of the build operations enclosing the given sample, outermost first,
     * or {@code null} if no build operation was running on the sample's thread at that time.
     */
    @Nullable
    List<String> operationChainAt(IItem sample) {
        Operation innermost = innermostOperationAt(sample);
        return innermost == null ? null : chainOf(innermost);
    }

    /**
     * Returns the innermost build operation running on the sample's thread at the sample's time, if any.
     */
    @Nullable
    Operation innermostOperationAt(IItem sample) {
        IType<IItem> type = ItemToolkit.getItemType(sample);
        IMemberAccessor<IMCThread, IItem> threadAccessor = JfrAttributes.EVENT_THREAD.getAccessor(type);
        IMemberAccessor<IQuantity, IItem> timeAccessor = JfrAttributes.START_TIME.getAccessor(type);
        if (threadAccessor == null || timeAccessor == null) {
            return null;
        }
        IMCThread thread = threadAccessor.getMember(sample);
        IQuantity time = timeAccessor.getMember(sample);
        if (thread == null || thread.getThreadId() == null || time == null) {
            return null;
        }
        ThreadOperations operations = operationsByThread.get(thread.getThreadId());
        if (operations == null) {
            return null;
        }
        return operations.innermostAt(toEpochNanos(time));
    }

    Collection<Operation> operations() {
        return operationsById.values();
    }

    /**
     * Returns the operation and its parents, innermost first.
     */
    List<Operation> ancestry(Operation operation) {
        if (operation.ancestry == null) {
            List<Operation> ancestry = new ArrayList<>();
            // Parents may run on other threads, so follow parent ids rather than per-thread nesting
            for (Operation current = operation; current != null && ancestry.size() <= operationsById.size(); current = operationsById.get(current.parentId)) {
                ancestry.add(current);
            }
            operation.ancestry = ancestry;
        }
        return operation.ancestry;
    }

    private List<String> chainOf(Operation operation) {
        if (operation.chain == null) {
            List<String> chain = ancestry(operation).stream().map(o -> o.displayName).collect(Collectors.toList());
            Collections.reverse(chain);
            operation.chain = chain;
        }
        return operation.chain;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static IMemberAccessor<Object, IItem> fieldAccessor(IType<IItem> type, String identifier) {
        for (IAccessorKey<?> key : type.getAccessorKeys().keySet()) {
            if (key.getIdentifier().equals(identifier)) {
                return type.getAccessor((IAccessorKey<Object>) key);
            }
        }
        return null;
    }

    private static long toLong(Object value) {
        if (value instanceof IQuantity) {
            return ((IQuantity) value).longValue();
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return 0;
    }

    private static long toEpochNanos(IQuantity time) {
        return time.clampedLongValueIn(UnitLookup.EPOCH_NS);
    }

    static class Operation {
        final long id;
        final long parentId;
        final long applicationId;
        String displayName;
        final long start;
        final long end;
        /**
         * The operation on the same thread that encloses this one in time, if any.
         */
        Operation enclosing;
        List<Operation> ancestry;
        List<String> chain;

        Operation(long id, long parentId, long applicationId, String displayName, long start, long end) {
            this.id = id;
            this.parentId = parentId;
            this.applicationId = applicationId;
            this.displayName = displayName;
            this.start = start;
            this.end = end;
        }
    }

    /**
     * Operations of one thread, sorted by start time. Operations on a single thread nest properly.
     */
    private static class ThreadOperations {
        private final Operation[] operations;
        private final long[] starts;

        ThreadOperations(List<Operation> unsorted) {
            // Enclosing operations first when they start at the same time
            operations = unsorted.stream()
                .sorted(Comparator.<Operation>comparingLong(o -> o.start).thenComparing(o -> -o.end))
                .toArray(Operation[]::new);
            starts = new long[operations.length];
            Deque<Operation> open = new ArrayDeque<>();
            for (int i = 0; i < operations.length; i++) {
                Operation operation = operations[i];
                starts[i] = operation.start;
                while (!open.isEmpty() && open.peek().end < operation.start) {
                    open.pop();
                }
                operation.enclosing = open.peek();
                open.push(operation);
            }
        }

        @Nullable
        Operation innermostAt(long time) {
            int index = lastStartingAtOrBefore(time);
            Operation candidate = index < 0 ? null : operations[index];
            while (candidate != null && candidate.end < time) {
                candidate = candidate.enclosing;
            }
            return candidate;
        }

        private int lastStartingAtOrBefore(long time) {
            int low = 0;
            int high = starts.length - 1;
            int result = -1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                if (starts[mid] <= time) {
                    result = mid;
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            return result;
        }
    }
}
