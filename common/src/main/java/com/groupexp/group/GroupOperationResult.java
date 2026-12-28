package com.groupexp.group;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * An explicit, typed outcome of a {@link GroupService} operation: either a success carrying a
 * value of type {@code T}, or a failure carrying a {@link GroupOperationError} and a
 * human-readable detail message. Deliberately modeled as a result object rather than an exception
 * so that expected domain conditions (invalid name, duplicate group, wrong membership state,
 * etc.) are ordinary control flow for callers such as commands, networking, and the HUD.
 *
 * @param <T> the type of value produced on success; use {@link Void} for operations that only
 *            signal success/failure
 */
public final class GroupOperationResult<T> {

    private final boolean success;
    private final T value;
    private final GroupOperationError error;
    private final String message;

    private GroupOperationResult(boolean success, T value, GroupOperationError error, String message) {
        this.success = success;
        this.value = value;
        this.error = error;
        this.message = message;
    }

    /**
     * @return a successful result carrying {@code value}
     */
    public static <T> GroupOperationResult<T> success(T value) {
        return new GroupOperationResult<>(true, value, null, null);
    }

    /**
     * @return a successful result carrying no value, for operations such as {@code leaveGroup}
     * that only need to signal success
     */
    public static GroupOperationResult<Void> success() {
        return new GroupOperationResult<>(true, null, null, null);
    }

    /**
     * @return a failed result carrying the given {@code error} and a human-readable
     * {@code message} describing the specific failure (e.g. which name or player was involved)
     */
    public static <T> GroupOperationResult<T> failure(GroupOperationError error, String message) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(message, "message");
        return new GroupOperationResult<>(false, null, error, message);
    }

    /**
     * @return {@code true} if this result represents success
     */
    public boolean isSuccess() {
        return success;
    }

    /**
     * @return {@code true} if this result represents failure
     */
    public boolean isFailure() {
        return !success;
    }

    /**
     * @return the success value
     * @throws NoSuchElementException if this result is a failure
     */
    public T value() {
        if (!success) {
            throw new NoSuchElementException("Cannot get value of a failed result: " + message);
        }
        return value;
    }

    /**
     * @return the success value, or {@link Optional#empty()} if this result is a failure
     */
    public Optional<T> valueOptional() {
        return success ? Optional.ofNullable(value) : Optional.empty();
    }

    /**
     * @return the failure reason
     * @throws NoSuchElementException if this result is a success
     */
    public GroupOperationError error() {
        if (success) {
            throw new NoSuchElementException("Cannot get error of a successful result");
        }
        return error;
    }

    /**
     * @return the failure reason, or {@code null} if this result is a success
     */
    public GroupOperationError errorOrNull() {
        return error;
    }

    /**
     * @return a human-readable detail message; present for failures, {@code null} for successes
     * unless one was otherwise supplied
     */
    public String message() {
        return message;
    }

    /**
     * Transforms the success value, leaving a failure untouched.
     */
    public <R> GroupOperationResult<R> map(Function<? super T, ? extends R> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return success ? GroupOperationResult.success(mapper.apply(value)) : GroupOperationResult.failure(error, message);
    }

    @Override
    public String toString() {
        return success ? "Success[" + value + "]" : "Failure[" + error + ": " + message + "]";
    }
}
