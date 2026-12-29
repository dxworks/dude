package lrg.dude.duplication;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Exact matched physical-line sets, independent of gaps in a composed clone span. */
public final class DuplicationFragments {
    private DuplicationFragments() { }
    public static void write(Duplication[] fragments, Path target) throws IOException {
        SortedSet<String> rows = new TreeSet<>();
        for (Duplication fragment : fragments) {
            if (fragment.isSelfDuplication()) continue;
            if (fragment.referenceRanges().length == 0 || fragment.duplicateRanges().length == 0)
                throw new IllegalStateException("Missing exact matched lines for " + fragment);
            String first = fragment.getReferenceCode().getEntityName().replace('\\', '/');
            String second = fragment.getDuplicateCode().getEntityName().replace('\\', '/');
            int[] left = fragment.referenceRanges(), right = fragment.duplicateRanges();
            if (first.compareTo(second) > 0) {
                String tmp = first; first = second; second = tmp;
                int[] swapped = left; left = right; right = swapped;
            }
            rows.add(csv(first) + "," + csv(second) + "," + csv(lines(left)) + "," + csv(lines(right)) + "," + fragment.copiedLength());
        }
        if (target.toAbsolutePath().getParent() != null) Files.createDirectories(target.toAbsolutePath().getParent());
        Files.writeString(target, "source,target,source_lines,target_lines,copied_length\n" + String.join("\n", rows) + (rows.isEmpty() ? "" : "\n"));
    }
    private static String lines(int[] ranges) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < ranges.length; i += 2) result.add(ranges[i] == ranges[i+1] ? "" + ranges[i] : ranges[i] + "-" + ranges[i+1]);
        return String.join(";", result);
    }
    private static String csv(String value) { return "\"" + value.replace("\"", "\"\"") + "\""; }
}
