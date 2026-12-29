package lrg.dude.duplication;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SuffixTreeProcessorTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void reportsSelfAndCrossFileClonesInOrderWithoutReusingMatches() {
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{
                method("first", "a", "b", "c", "a", "b", "c"),
                method("second", "a", "b", "c")
        });
        processor.setParams(new Parameters(2, 0, 2, true));

        processor.run();

        assertResults(processor,
                "[first,1,3] - [first,4,6] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3",
                "[first,1,3] - [second,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3",
                "[first,4,6] - [second,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3");
        assertEquals(9, processor.getNumberOfDots());
        assertEquals(9, processor.getNumberOfDuplicatedLines());
    }

    @Test
    public void followsAGapAndReportsOriginalLineNumbers() {
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{
                method("first", "a", " ", "b", "original", "c", "d"),
                method("second", "a", "b", "changed", "c", "d")
        });
        processor.setParams(new Parameters(5, 1, 2, true));

        processor.run();

        assertResults(processor,
                "[first,1,6] - [second,1,5] - copiedLength = 5 (realLength = 5) - type = MODIFIED - signature = E2.M1.E2");
        assertEquals(11, processor.getNumberOfRawLines());
        assertEquals(10, processor.getNumberOfCleanLines());
        assertEquals(8, processor.getNumberOfDuplicatedLines());
    }

    @Test
    public void treatsTrailingNullsAsTheSameLineAcrossRepeatedTrieKeyReplacements() {
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{
                method("first", "a", "b\0", "c"),
                method("second", "a\0", "b", "c\0"),
                method("third", "a", "b\0", "c")
        });
        processor.setParams(new Parameters(3, 0, 3, true));

        processor.run();

        assertResults(processor,
                "[first,1,3] - [second,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3",
                "[first,1,3] - [third,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3",
                "[second,1,3] - [third,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3");
        assertEquals(9, processor.getNumberOfDots());
    }

    @Test
    public void comparesOnlyAgainstTheSelectedReference() {
        NamedMethod first = new NamedMethod("first", "a", "b", "c", "extra");
        NamedMethod second = new NamedMethod("second", "a", "b", "c", "extra");
        NamedMethod reference = new NamedMethod("reference", "a", "b", "c");
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{first, second, reference}, reference);
        processor.setParams(new Parameters(3, 0, 3, true));

        processor.run();

        assertResults(processor,
                "[reference,1,3] - [second,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3",
                "[reference,1,3] - [first,1,3] - copiedLength = 3 (realLength = 3) - type = EXACT - signature = E3");
        assertEquals(6, processor.getNumberOfDots());
    }

    @Test
    public void reportsSingleLineClonesWhenConfigured() {
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{
                method("first", "a"),
                method("second", "a")
        });
        processor.setParams(new Parameters(1, 0, 1, true));

        processor.run();

        assertResults(processor,
                "[first,1,1] - [second,1,1] - copiedLength = 1 (realLength = 1) - type = EXACT - signature = E1");
    }

    @Test
    public void recordsOutOfOrderRunsAndLeavesGapsAndOtherDiagonalsUnused() {
        LineMatchIndex matches = new LineMatchIndex(16, 16);
        matches.markUsedRun(6, 10, 12);
        matches.markUsedRun(1, 5, 7);

        assertTrue(matches.isUsed(1, 5));
        assertFalse(matches.isUsed(4, 8));
        assertFalse(matches.isUsed(2, 5));
        assertTrue(matches.isUsed(6, 10));

        matches.markUsedRun(4, 8, 9);
        matches.advancePastColumn(7);
        assertTrue(matches.isUsed(4, 8));
        assertTrue(matches.isUsed(8, 12));
        matches.clearUsedRuns();
        assertFalse(matches.isUsed(8, 12));
    }

    @Test
    public void appendsRunsAfterMergingAndPruning() {
        LineMatchIndex matches = new LineMatchIndex(32, 32);
        matches.markUsedRun(1, 5, 6);
        matches.markUsedRun(5, 9, 10);
        matches.markUsedRun(8, 12, 13);

        matches.markUsedRun(3, 7, 11);
        matches.markUsedRun(10, 14, 14);
        matches.markUsedRun(12, 16, 16);

        assertTrue(matches.isUsed(10, 14));
        assertFalse(matches.isUsed(11, 15));
        assertTrue(matches.isUsed(12, 16));

        matches.advancePastColumn(16);
        assertFalse(matches.isUsed(13, 17));

        matches.markUsedRun(14, 18, 19);
        assertTrue(matches.isUsed(14, 18));
    }

    @Test
    public void scansMillionsOfEqualLinePairsWithA48MiBHeapAndNoCloneResults() throws Exception {
        assertRepeatedLinesScan("isolated");
    }

    @Test
    public void reportsDenseClonesWithA48MiBHeap() throws Exception {
        assertRepeatedLinesScan("dense");
    }

    private void assertRepeatedLinesScan(String workload) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path output = temporaryFolder.newFile().toPath();
        Process scan = new ProcessBuilder(java.toString(), "-Xmx48m", "-cp", classpath,
                RepeatedLinesScan.class.getName(), workload)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();

        try {
            assertTrue(workload + " repeated-lines scan timed out", scan.waitFor(60, TimeUnit.SECONDS));
            assertEquals(Files.readString(output), 0, scan.exitValue());
        } finally {
            scan.destroyForcibly();
        }
    }

    @Test
    public void fragmentEvidenceRetainsMatchedLinesAndDeduplicatesMirrors() throws Exception {
        SuffixTreeProcessor processor = new SuffixTreeProcessor(new Entity[]{
                method("first", "a", "", "b", "c"), method("second", "a", "b", "", "c")});
        processor.setParams(new Parameters(3, 0, 3, true));
        processor.run();
        Duplication fragment = processor.getSearchResults()[0];
        assertEquals(java.util.List.of(1, 3, 4), fragment.referenceLines());
        assertEquals(java.util.List.of(1, 2, 4), fragment.duplicateLines());
        Path target = temporaryFolder.getRoot().toPath().resolve("fragments.csv");
        DuplicationFragments.write(new Duplication[]{fragment, fragment.makeInvert(), fragment}, target);
        assertEquals(2, Files.readAllLines(target).size());
        assertTrue(Files.readString(target).contains("1;3-4"));
    }

    @Test
    public void ignoredOverlongLinesDoNotShiftPhysicalCoordinates() throws Exception {
        Path source = temporaryFolder.getRoot().toPath().resolve("long.java");
        Files.writeString(source, "a\n" + "x".repeat(DuDe.maxLineSize + 1) + "\nb\nc\n");
        SourceFile file = new SourceFile(source.toFile(), "long.java");
        assertEquals(4, file.getCode().size());
        assertEquals("", file.getCode().get(1));
        assertEquals("b", file.getCode().get(2));
    }

    @Test
    public void emptyExtractionReplacesEarlierLegacyResults() throws Exception {
        Path root=temporaryFolder.getRoot().toPath();
        Files.writeString(root.resolve("sample-external_duplication.csv"),"a,b,99\n");
        Files.writeString(root.resolve("sample-internal_duplication.json"),"[{\"value\":99}]");
        DuDe.emptyOutputs(root,"sample");
        assertEquals("",Files.readString(root.resolve("sample-external_duplication.csv")));
        assertEquals("[]\n",Files.readString(root.resolve("sample-internal_duplication.json")));
    }

    private static Method method(String name, String... lines) {
        return new Method(name, new StringList(lines));
    }

    private static void assertResults(SuffixTreeProcessor processor, String... expected) {
        String[] actual = Arrays.stream(processor.getSearchResults()).map(Duplication::toString).toArray(String[]::new);
        assertArrayEquals(expected, actual);
    }

    private static final class NamedMethod extends Method implements IMethodEntity {
        private final IAbstractEntity method;

        private NamedMethod(String name, String... lines) {
            super(name, new StringList(lines));
            method = () -> name;
        }

        @Override
        public IAbstractEntity getMethod() {
            return method;
        }
    }

    public static final class RepeatedLinesScan {
        public static void main(String[] args) {
            boolean dense = args[0].equals("dense");
            Entity[] files = new Entity[dense ? 2 : 4];
            for (int file = 0; file < files.length; file++) {
                String[] lines = new String[1600];
                for (int line = 0; line < lines.length; line++) {
                    lines[line] = dense || line % 2 == 0 ? "repeat();" : "unique_" + file + "_" + line + "();";
                }
                files[file] = method("file-" + file, lines);
            }
            SuffixTreeProcessor processor = new SuffixTreeProcessor(files);
            processor.setParams(new Parameters(30, 2, 10, true));

            processor.run();

            assertEquals(5_118_400, processor.getNumberOfDots());
            assertEquals(dense ? 14_333 : 0, processor.getSearchResults().length);
        }
    }
}
