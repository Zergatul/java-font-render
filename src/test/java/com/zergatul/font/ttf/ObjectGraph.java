package com.zergatul.font.ttf;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Finds out what an object keeps in memory, for tests in any package. */
public final class ObjectGraph {

    private ObjectGraph() {}

    /**
     * Follows all references, including those within arrays, collections and optional values. Other classes of the JDK
     * are included, but not followed.
     */
    public static Set<Object> reachable(Object... roots) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Object> open = new ArrayList<>(List.of(roots)); // not recursive, because lists can be long
        while (!open.isEmpty()) {
            Object object = open.removeLast();
            if (object == null || object instanceof Enum<?> || !seen.add(object)) {
                continue;
            }
            switch (object) {
                case Optional<?> optional -> open.add(optional.orElse(null));
                case Map<?, ?> map -> {
                    open.addAll(map.keySet());
                    open.addAll(map.values());
                }
                case Iterable<?> elements -> elements.forEach(open::add);
                default -> addFields(object, open);
            }
        }
        return seen;
    }

    private static void addFields(Object object, List<Object> open) {
        Class<?> type = object.getClass();
        if (type.isArray()) {
            for (int i = 0; !type.getComponentType().isPrimitive() && i < Array.getLength(object); i++) {
                open.add(Array.get(object, i));
            }
            return;
        }
        for (Field field : fields(type)) {
            if (!field.getType().isPrimitive()) {
                try {
                    field.setAccessible(true);
                    open.add(field.get(object));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    /** Returns the instance fields of a class and its superclasses, or none for a class of the JDK. */
    static List<Field> fields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> declaring = type; declaring != null && !declaring.getName().startsWith("java.");
                declaring = declaring.getSuperclass()) {
            for (Field field : declaring.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }
}
