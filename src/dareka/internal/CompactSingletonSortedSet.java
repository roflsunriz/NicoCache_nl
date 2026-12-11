package dareka.internal;

import java.util.AbstractSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.SortedSet;

/**
 * Memory-compact immutable singleton {@link SortedSet} for single-quality video IDs.
 *
 * <p>Derived from {@code formal/cache-reader/CacheReader/CostModel.lean}:
 * replaces a ~240-byte {@code ConcurrentSkipListSet} with a ~24-byte single-field
 * wrapper for the 99%+ of video IDs that hold only one cached quality, upgrading
 * transparently to {@code ConcurrentSkipListSet} when a second distinct quality
 * is registered.</p>
 */
public final class CompactSingletonSortedSet<E extends Comparable<? super E>>
        extends AbstractSet<E> implements SortedSet<E> {

    private final E element;

    public CompactSingletonSortedSet(E element) {
        this.element = Objects.requireNonNull(element, "element");
    }

    public E getElement() {
        return element;
    }

    @Override
    public int size() {
        return 1;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public boolean contains(Object o) {
        return element.equals(o);
    }

    @Override
    public Iterator<E> iterator() {
        return Collections.singleton(element).iterator();
    }

    @Override
    public Comparator<? super E> comparator() {
        return null;
    }

    @Override
    public E first() {
        return element;
    }

    @Override
    public E last() {
        return element;
    }

    @Override
    public SortedSet<E> subSet(E fromElement, E toElement) {
        if (fromElement.compareTo(toElement) > 0) {
            throw new IllegalArgumentException("fromElement > toElement");
        }
        if (element.compareTo(fromElement) >= 0 && element.compareTo(toElement) < 0) {
            return this;
        }
        return Collections.emptySortedSet();
    }

    @Override
    public SortedSet<E> headSet(E toElement) {
        if (element.compareTo(toElement) < 0) {
            return this;
        }
        return Collections.emptySortedSet();
    }

    @Override
    public SortedSet<E> tailSet(E fromElement) {
        if (element.compareTo(fromElement) >= 0) {
            return this;
        }
        return Collections.emptySortedSet();
    }
}
