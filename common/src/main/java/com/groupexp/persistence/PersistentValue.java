package com.groupexp.persistence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A small, dependency-free tree of primitive values used to durably represent domain state
 * without any Minecraft/loader dependency in the common module.
 * <p>
 * The shape deliberately mirrors Minecraft's NBT value model ({@code CompoundTag}, list, string,
 * and integer tags), so a loader adapter can bridge a {@link Compound} to and from a real
 * {@code CompoundTag} field-by-field (e.g. {@code compound.putString(...)} &harr;
 * {@code tag.putString(...)}) without needing any translation logic beyond that mechanical
 * mapping. Until such an adapter exists, this tree is also fully self-sufficient: it can be
 * traversed, compared, and (if desired) serialized to a simple text form by common code and tests
 * with no loader present at all.
 * <p>
 * All implementations are immutable value types.
 */
public sealed interface PersistentValue {

    /**
     * An ordered string-keyed map of {@link PersistentValue}s, analogous to NBT's
     * {@code CompoundTag}.
     */
    record Compound(Map<String, PersistentValue> values) implements PersistentValue {

        public Compound {
            values = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, "values")));
        }

        /** @return a new, empty {@link Compound} */
        public static Compound empty() {
            return new Compound(Map.of());
        }

        /** @return a mutable {@link Builder} for constructing a {@link Compound} field-by-field */
        public static Builder builder() {
            return new Builder();
        }

        /** @return {@code true} if this compound has no entry for {@code key} */
        public boolean has(String key) {
            return values.containsKey(key);
        }

        /** @return the raw value stored under {@code key}, if present */
        public Optional<PersistentValue> get(String key) {
            return Optional.ofNullable(values.get(key));
        }

        /**
         * @return the string stored under {@code key}
         * @throws PersistentDataException if {@code key} is absent or not a {@link Str}
         */
        public String getString(String key) {
            return as(key, Str.class).value();
        }

        /**
         * @return the string stored under {@code key}, or {@code Optional.empty()} if absent
         * @throws PersistentDataException if {@code key} is present but not a {@link Str}
         */
        public Optional<String> getStringOptional(String key) {
            return has(key) ? Optional.of(getString(key)) : Optional.empty();
        }

        /**
         * @return the int stored under {@code key}
         * @throws PersistentDataException if {@code key} is absent or not an {@link I32}
         */
        public int getInt(String key) {
            return as(key, I32.class).value();
        }

        /**
         * @return the long stored under {@code key}
         * @throws PersistentDataException if {@code key} is absent or not an {@link I64}
         */
        public long getLong(String key) {
            return as(key, I64.class).value();
        }

        /**
         * @return the compound stored under {@code key}
         * @throws PersistentDataException if {@code key} is absent or not a {@link Compound}
         */
        public Compound getCompound(String key) {
            return as(key, Compound.class);
        }

        /**
         * @return the list stored under {@code key}
         * @throws PersistentDataException if {@code key} is absent or not a {@link ListValue}
         */
        public ListValue getList(String key) {
            return as(key, ListValue.class);
        }

        private <T extends PersistentValue> T as(String key, Class<T> type) {
            PersistentValue value = values.get(key);
            if (value == null) {
                throw new PersistentDataException("Missing required field '" + key + "'");
            }
            if (!type.isInstance(value)) {
                throw new PersistentDataException(
                        "Field '" + key + "' must be a " + type.getSimpleName() + ", but was "
                                + value.getClass().getSimpleName());
            }
            return type.cast(value);
        }

        /** Incrementally builds an immutable {@link Compound}. */
        public static final class Builder {

            private final Map<String, PersistentValue> values = new LinkedHashMap<>();

            public Builder put(String key, PersistentValue value) {
                values.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
                return this;
            }

            public Builder putString(String key, String value) {
                return put(key, new Str(value));
            }

            public Builder putInt(String key, int value) {
                return put(key, new I32(value));
            }

            public Builder putLong(String key, long value) {
                return put(key, new I64(value));
            }

            public Builder putList(String key, List<? extends PersistentValue> items) {
                return put(key, new ListValue(List.copyOf(items)));
            }

            public Compound build() {
                return new Compound(values);
            }
        }
    }

    /** An ordered, homogeneous-in-practice list of {@link PersistentValue}s. */
    record ListValue(List<PersistentValue> items) implements PersistentValue {

        public ListValue {
            items = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(items, "items")));
        }

        /** @return a new, empty {@link ListValue} */
        public static ListValue empty() {
            return new ListValue(List.of());
        }

        public int size() {
            return items.size();
        }

        /**
         * @return the compound at {@code index}
         * @throws PersistentDataException if the element at {@code index} is not a {@link Compound}
         */
        public Compound getCompound(int index) {
            PersistentValue value = items.get(index);
            if (!(value instanceof Compound compound)) {
                throw new PersistentDataException(
                        "List element " + index + " must be a Compound, but was " + value.getClass().getSimpleName());
            }
            return compound;
        }
    }

    /** A UTF-8 string value, analogous to NBT's {@code StringTag}. */
    record Str(String value) implements PersistentValue {
        public Str {
            Objects.requireNonNull(value, "value");
        }
    }

    /** A 32-bit signed integer value, analogous to NBT's {@code IntTag}. */
    record I32(int value) implements PersistentValue {
    }

    /** A 64-bit signed integer value, analogous to NBT's {@code LongTag}. */
    record I64(long value) implements PersistentValue {
    }
}
