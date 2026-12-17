package lrg.dude.duplication;

import org.ardverk.collection.PatriciaTrie;
import org.ardverk.collection.StringKeyAnalyzer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class LineMatchIndex {
    private final PatriciaTrie<String, LinePositions> positionsByCode = new PatriciaTrie<>(StringKeyAnalyzer.INSTANCE);
    private final LinePositions[] positionsByColumn;
    private final int[] candidateCounts;
    private final UsedRanges[] usedRangesByDiagonal;
    private final List<Integer> usedDiagonals = new ArrayList<>();
    private final int rowLimit;
    private int indexedColumns;
    private int firstUnprocessedColumn;

    LineMatchIndex(int lineCount, int rowLimit) {
        positionsByColumn = new LinePositions[lineCount];
        candidateCounts = new int[lineCount];
        usedRangesByDiagonal = new UsedRanges[lineCount];
        this.rowLimit = rowLimit;
    }

    int addColumn(String code) {
        int column = indexedColumns++;
        LinePositions positions = positionsFor(code);
        positionsByColumn[column] = positions;
        int candidateCount = positions.size;
        candidateCounts[column] = candidateCount;
        if (column < rowLimit) {
            positions.add(column);
        }
        return candidateCount;
    }

    private LinePositions positionsFor(String code) {
        LinePositions positions = positionsByCode.get(code);
        if (positions != null) {
            return positions;
        }

        LinePositions newPositions = new LinePositions();
        positions = positionsByCode.put(code, newPositions);
        if (positions != null) {
            // Trie insertion can equate distinct strings whose bits differ only by trailing zeroes.
            positionsByCode.put(code, positions);
            return positions;
        }
        return newPositions;
    }

    int candidateCount(int column) {
        return candidateCounts[column];
    }

    int candidateRow(int column, int candidate) {
        return positionsByColumn[column].get(candidate);
    }

    // Checks whether a cell matches and is unused. The lookup can prune expired runs.
    boolean canUse(int row, int column) {
        return row >= 0 && row < column && column < indexedColumns && row < rowLimit
                && positionsByColumn[row] == positionsByColumn[column] && !isUsed(row, column);
    }

    // Prunes runs that end before the search cursor on this cell's diagonal.
    boolean isUsed(int row, int column) {
        UsedRanges ranges = usedRangesByDiagonal[column - row];
        return ranges != null && ranges.contains(column, firstUnprocessedColumn);
    }

    void markUsedRun(int startRow, int startColumn, int endColumn) {
        int diagonal = startColumn - startRow;
        UsedRanges ranges = usedRangesByDiagonal[diagonal];
        if (ranges == null) {
            ranges = new UsedRanges();
            usedRangesByDiagonal[diagonal] = ranges;
            usedDiagonals.add(diagonal);
        }
        ranges.discardBefore(firstUnprocessedColumn);
        ranges.add(startColumn, endColumn);
    }

    /**
     * Advances the search cursor past the processed column. Later probes must use
     * columns at or after the new cursor.
     */
    void advancePastColumn(int column) {
        firstUnprocessedColumn = column + 1;
    }

    void clearUsedRuns() {
        // Every trace stays within the current file's columns.
        for (int diagonal : usedDiagonals) {
            usedRangesByDiagonal[diagonal] = null;
        }
        usedDiagonals.clear();
    }

    private static final class UsedRanges {
        private UsedRange first;
        private UsedRange last;

        private boolean contains(int column, int firstUnprocessedColumn) {
            discardBefore(firstUnprocessedColumn);
            UsedRange range = first;
            while (range != null && range.endColumn < column) {
                range = range.next;
            }
            return range != null && range.startColumn <= column;
        }

        private void discardBefore(int column) {
            while (first != null && first.endColumn < column) {
                first = first.next;
                if (first == null) {
                    last = null;
                }
            }
        }

        private void add(int startColumn, int endColumn) {
            if (last == null) {
                first = new UsedRange(startColumn, endColumn, null);
                last = first;
                return;
            }

            // Runs from one trace arrive in column order. Earlier runs may need insertion.
            if (startColumn >= last.startColumn) {
                if (startColumn <= last.endColumn + 1) {
                    last.endColumn = Math.max(last.endColumn, endColumn);
                } else {
                    last.next = new UsedRange(startColumn, endColumn, null);
                    last = last.next;
                }
                return;
            }

            UsedRange previous = null;
            UsedRange range = first;
            // The new start precedes the tail's start, so this walk stops by the tail.
            while (range.endColumn + 1 < startColumn) {
                previous = range;
                range = range.next;
            }

            if (endColumn + 1 < range.startColumn) {
                UsedRange inserted = new UsedRange(startColumn, endColumn, range);
                if (previous == null) {
                    first = inserted;
                } else {
                    previous.next = inserted;
                }
                return;
            }

            range.startColumn = Math.min(range.startColumn, startColumn);
            range.endColumn = Math.max(range.endColumn, endColumn);
            while (range.next != null && range.next.startColumn <= range.endColumn + 1) {
                range.endColumn = Math.max(range.endColumn, range.next.endColumn);
                range.next = range.next.next;
            }
            if (range.next == null) {
                last = range;
            }
        }
    }

    private static final class UsedRange {
        private int startColumn;
        private int endColumn;
        private UsedRange next;

        private UsedRange(int startColumn, int endColumn, UsedRange next) {
            this.startColumn = startColumn;
            this.endColumn = endColumn;
            this.next = next;
        }
    }

    private static final class LinePositions {
        private int size;
        private int firstRow;
        private int[] laterRows;

        private int get(int index) {
            return index == 0 ? firstRow : laterRows[index - 1];
        }

        private void add(int row) {
            if (size == 0) {
                firstRow = row;
            } else {
                int index = size - 1;
                if (laterRows == null) {
                    laterRows = new int[4];
                } else if (index == laterRows.length) {
                    laterRows = Arrays.copyOf(laterRows, index + (index >> 1));
                }
                laterRows[index] = row;
            }
            size++;
        }
    }
}
