package lrg.dude.duplication;

import org.dxworks.linguist.Linguist;
import org.dxworks.utils.ignorer.Ignorer;
import org.dxworks.utils.ignorer.IgnorerBuilder;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Collectors;

public class SuffixTreeProcessor extends Processor {
    public static final String SPLIT_STRING = "\r\n|\r|\n";

    private ArrayList<Observer> observers = new ArrayList<Observer>();

    private Linguist linguist;
    private Ignorer ignorer;
    private List<String> whiteList;

    private Entity[] entities;
    private IMethodEntity referenceEntity;
    private MatrixLineList matrixLines;
    private DuplicationList duplicates;

    private StringCompareStrategy compareStrategy;

    private Parameters params = new Parameters(0, 1, 2, false);

    // statistical data
    private long numberOfRawLines = 0;
    private long numberOfDots = 0; // in half of the matrix (non-redundant)
    private long numberOfDuplicatedLines = 0;

    public SuffixTreeProcessor(String linguistFile, String ignoreFile, String whiteListPath, String path, StringCompareStrategy compareStrategy) throws IOException {
        this.linguist = new Linguist(Path.of(linguistFile).toFile());
        this.ignorer = new IgnorerBuilder(Path.of(ignoreFile)).compile();
        if (whiteListPath != null) {
            try {
                this.whiteList = Files.readAllLines(Paths.get(whiteListPath));
            } catch (Exception e) {
                System.out.println("Could not read whitelist file.");
                e.printStackTrace();
            }
        }
        Path root = Paths.get(path).toAbsolutePath();

        this.compareStrategy = compareStrategy;
        long start = System.currentTimeMillis();
        DirectoryReader directoryReader = new DirectoryReader(path);

        if (path.endsWith("/") || path.endsWith("\\")) path = path.substring(0, path.length() - 1);

        PrintWriter ignoredFiles = new PrintWriter("ignored_files.csv");
        PrintWriter linesTooLong = new PrintWriter("ignored_lines.csv");

        int counterSmall = 0;
        int counterLarge = 0;

        int countFilesWithIgnoredLines = 0;
        int countIgnoredLines = 0;

        ignoredFiles.println("filename,size,category,categoryThreshold");
        linesTooLong.println("filename,lineNumber,size,threshold");

        final ArrayList<File> filesRecursive = directoryReader.getFilesRecursive();
        final int allFilesSize = filesRecursive.size();
        List<File> files;

        if (whiteList != null) {
            files = filesRecursive.stream()
                    .filter(file -> {
                        String relativeFileName = root.relativize(file.toPath().toAbsolutePath()).normalize().toString();
                        return whiteList.contains(relativeFileName);
                    })
                    .collect(Collectors.toList());
        } else {
            files = filesRecursive.stream()
                    .filter(file -> ignorer.accepts(file.getAbsolutePath()) && isSourceFile(file))
                    .collect(Collectors.toList());
        }

        System.out.println("Ignored " + (allFilesSize - files.size()) + " files from ignore file (out of " + allFilesSize + " files)");

        ArrayList<Entity> allFiles = new ArrayList<>();
        for (File currentFile : files) {
            // this check is needed to filter only source files, else it will throw an
            // exception
            String shortName = root.relativize(currentFile.toPath().toAbsolutePath()).normalize().toString();

            Entity aFile = new SourceFile(currentFile, shortName);

            List<String> ignoredLines = ((SourceFile) aFile).ignoredLines;
            if (ignoredLines.size() > 0) {
                countIgnoredLines += ignoredLines.size();
                countFilesWithIgnoredLines++;
                ignoredLines.forEach(line -> linesTooLong.println(line));
            }

            int lines = aFile.getCode().size();
            if (lines < DuDe.minFileSize || lines < DuDe.minDuplicationLength) {
                ignoredFiles.println(aFile.getName() + "," + lines + ",SMALL," + DuDe.minDuplicationLength);
                counterSmall++;
            } else if (lines >= DuDe.maxFileSize) {
                ignoredFiles.println(aFile.getName() + "," + lines + ",LARGE," + DuDe.maxFileSize);
                counterLarge++;
            } else allFiles.add(aFile);
        }
        entities = allFiles.toArray(new Entity[allFiles.size()]);
        long stop = System.currentTimeMillis();
        System.out.print("\nDUDE: Got " + entities.length + " files in: ");
        System.out.println(TimeMeasurer.convertTimeToString(stop - start) + "\n");

        if (counterSmall > 0)
            System.out.println("Ignored " + counterSmall + " too small files (<" + DuDe.minDuplicationLength + ")");
        if (counterLarge > 0)
            System.out.println("Ignored " + counterLarge + " too large files (>=" + DuDe.maxFileSize + ")");
        if (countFilesWithIgnoredLines > 0)
            System.out.println("Ignored " + countIgnoredLines + " too large lines (> " + DuDe.maxLineSize + " characters) in " + countFilesWithIgnoredLines + " files");

        ignoredFiles.close();
        linesTooLong.close();
    }


    /**
     * Constructor for the alive mode
     *
     * @param methods Entities (methods from MeMoJ / MeMoRIA)
     */
    public SuffixTreeProcessor(Entity[] methods, StringCompareStrategy compareStrategy) {
        this.compareStrategy = compareStrategy;
        entities = methods;
        referenceEntity = null;
    }

    public SuffixTreeProcessor(Entity[] methods) {
        this(methods, new IdenticalCompareStrategy());
    }

    public SuffixTreeProcessor(Entity[] methods, IMethodEntity reference) {
        this(methods, new IdenticalCompareStrategy());
        referenceEntity = reference;
    }

    private boolean isSourceFile(File currentFile) {
        String absolutePath = currentFile.getAbsolutePath();

        for (String extension : DuDe.extensions) {
            if (!extension.isEmpty() && absolutePath.endsWith(extension) && isAcceptable())
                return true;
        }

        for (String filename : DuDe.fileNames) {
            String fname = absolutePath.substring(absolutePath.lastIndexOf(File.separator) + 1);

            if (fname.equals(filename) && isAcceptable()) {
                System.out.println(absolutePath + " included because it matches filename: " + filename);
                return true;
            }
        }

        return linguist.isOf(absolutePath, DuDe.languages.toArray(new String[0]));
    }

    private boolean isAcceptable() {
        return true;
    }

    public static double time;

    public void run() {
        time = 0.0;
        long startTime = System.currentTimeMillis();
        if (referenceEntity != null)
            rearrangeEntities();
        createNewMatrixLines(); /* cleans code */
        /* if(referenceEntity == null) */
        clusteredSearchWithSuffixTries();
        // else clusteredSearchWithReferenceEntity();

        numberOfDuplicatedLines = matrixLines.countDuplicatedLines();
        notifyObservers();
        long currentTimeMillis = System.currentTimeMillis();
        time = ((double) (currentTimeMillis - startTime)) / 1000.0;
        System.out.println("Computed duplications in: " + time + " seconds");
    }

    /**
     * Cleans the code of a single entity (method body, file)
     *
     * @param entity The entity to work on
     * @return an array of "clean" code (no whitespaces etc.)
     */
    private MatrixLineList entityToNewMatrixLines(Entity entity, int startPos) {
        StringList code = entity.getCode();
        numberOfRawLines += code.size();
        try {
            code = cleanCode(code);
        } catch (Throwable e) {
            e.printStackTrace();
        }

        /* create matrix lines */
        int matrixPos = startPos;
        MatrixLineList matrixLines = new MatrixLineList();
        for (int i = 0; i < code.size(); i++) {
            if (code.get(i).length() > 0) {
                matrixLines.add(new MatrixLine(code.get(i), entity, i + 1, matrixPos++));
            }
        }
        return matrixLines;
    }

    /**
     * Having the entities (method bodies, files etc.) the method will create an
     * array of Strings with "clean" code (without the code that should be ignored).
     *
     * @return array of "clean" code
     */
    public MatrixLineList createNewMatrixLines() {
        long start = System.currentTimeMillis();
        matrixLines = new MatrixLineList();
        int noOfMatrixLinesBefore, noOfMatrixLinesAfter;
        for (int i = 0; i < entities.length; i++) {
            noOfMatrixLinesBefore = matrixLines.size();

            if (entities[i] == null) {
                System.out.println("entities[" + i + "] is null");
            }

            matrixLines.addAll(entityToNewMatrixLines(entities[i], noOfMatrixLinesBefore));
            noOfMatrixLinesAfter = matrixLines.size();
            entities[i].setNoOfRelevantLines(noOfMatrixLinesAfter - noOfMatrixLinesBefore);
            setRelevantLinesForReferenceEntity(entities[i]);
        }
        long stop = System.currentTimeMillis();
        System.out.print("DUDE: Got " + matrixLines.size() + " lines of clean code in: ");
        System.out.println(TimeMeasurer.convertTimeToString(stop - start) + "\n");
        return matrixLines;
    }

    private void clusteredSearchWithSuffixTries() {
        int noOfEntities = entities.length;
        int rowLimit = referenceEntity == null ? matrixLines.size() : entities[0].getNoOfRelevantLines();
        LineMatchIndex matches = new LineMatchIndex(matrixLines.size(), rowLimit);

        duplicates = new DuplicationList();
        int startingMatrixColumn = 0;
        long first = System.currentTimeMillis();

        int crtPercent = 0;

        for (int j = 0; j < noOfEntities; j++) {
            int noOfColumns = entities[j].getNoOfRelevantLines();
            int endMatrixColumn = startingMatrixColumn + noOfColumns;

            int perc = j * 100 / noOfEntities;
            if (perc >= crtPercent + 5) {
                crtPercent = perc;
                System.err.println(crtPercent + "% files processed (" + j + "/" + noOfEntities + ")");
            }

            try {
                long start = System.currentTimeMillis();
                for (int column = startingMatrixColumn; column < endMatrixColumn; column++) {
                    numberOfDots += matches.addColumn(matrixLines.get(column).getCode());
                }
                searchDuplicates(matches, startingMatrixColumn, endMatrixColumn);
                double duration = (System.currentTimeMillis() - start) / 1000;
                if (referenceEntity == null && duration >= 1.0) {
                    System.err.println("File " + j + " of " + noOfEntities + ": " + entities[j].getName() + ": " + noOfColumns + " lines");
                    System.err.println("Search duplicates in matrix (" + endMatrixColumn + " x " + noOfColumns + ") in " + duration + " sec.");
                }
                startingMatrixColumn = endMatrixColumn;

            } catch (OutOfMemoryError e) {
                long stop = System.currentTimeMillis();
                long durationInSeconds = (stop - first) / 1000;
                System.err.println("Out of memory at file: " + entities[j].getName() + ": " + noOfColumns + " lines analysed in " + durationInSeconds + " seconds");
                System.exit(-1);
            }
        }
    }

    private void rearrangeEntities() {
        int referenceIndex = 0;
        if (referenceEntity == null)
            return;
        IMethodEntity firstEntity = (IMethodEntity) entities[0];
        if (firstEntity.getMethod() == referenceEntity.getMethod())
            return;

        for (referenceIndex = 1; ((IMethodEntity) entities[referenceIndex]).getMethod() != referenceEntity
                .getMethod(); referenceIndex++)
            ;

        if (referenceIndex >= entities.length) {
            System.out.println("ERROR");
            return;
        }

        entities[referenceIndex] = firstEntity;
        entities[0] = referenceEntity;
    }

    private void searchDuplicates(LineMatchIndex matches, int startColumn, int endColumn) {
        for (int column = startColumn; column < endColumn; column++) {
            int candidateCount = matches.candidateCount(column);
            for (int candidate = 0; candidate < candidateCount; candidate++) {
                int row = matches.candidateRow(column, candidate);
                if (matches.isUsed(row, column)) {
                    continue;
                }
                Duplication duplication = traceDuplication(matches, row, column);
                if (duplication != null) {
                    duplicates.add(duplication);
                }
            }
            matches.advancePastColumn(column);
        }
        matches.clearUsedRuns();
    }

    /**
     * Checks if the cell can be taken as part of the current duplication. Checks
     * out if the coordinate (reference.X+dx,reference.Y+dy) is within the matrix
     * boundaries, if it is a part of the same 2 entities as the current coordinate,
     * and if it is a duplication
     *
     * @param oldX the current row
     * @param oldY the current column
     * @param dx   the x bias
     * @param dy   the y bias
     * @return true if it is a valid coordinate, and false if not
     */
    private boolean validCoordinate(LineMatchIndex matches, int oldX, int oldY, int dx, int dy) {
        int newX = oldX + dx;
        int newY = oldY + dy;
        return matches.canUse(newX, newY)
                && matrixLines.get(newX).getEntity() == matrixLines.get(oldX).getEntity()
                && matrixLines.get(newY).getEntity() == matrixLines.get(oldY).getEntity();
    }

    /**
     * Tries to find a valid coordinate to be added to the current Duplication
     *
     * @param row The last row of the current Duplication
     * @param column The last column of the current Duplication
     * @return The next valid coordinate or null if none found
     */
    private Coordinate getNextCoordinate(LineMatchIndex matches, int row, int column, int currentExactSize) {
        if (validCoordinate(matches, row, column, 1, 1)) {
            return new Coordinate(row + 1, column + 1);
        }
        if (currentExactSize < params.getMinExactChunk())
            return null;
        for (int i = 1; i <= params.getMaxLineBias(); i++) {
            if (validCoordinate(matches, row, column, 1, 1 + i)) {
                return new Coordinate(row + 1, column + 1 + i);
            }
        }
        for (int i = 1; i <= params.getMaxLineBias(); i++) {
            if (validCoordinate(matches, row, column, 1 + i, 1)) {
                return new Coordinate(row + 1 + i, column + 1);
            }
        }
        for (int i = 1; i <= params.getMaxLineBias(); i++) {
            if (validCoordinate(matches, row, column, 1 + i, 1 + i)) {
                return new Coordinate(row + 1 + i, column + 1 + i);
            }
        }
        return null;
    }

    /**
     * Starting from a duplicate cell in the matrix, this method will try to follow
     * some pattern (diagonal) to group duplicate code lines into duplicate code
     * fragments
     *
     * @param rowNo Row number of the cell where the pattern tracing starts
     * @param colNo Column number of the cell where the pattern tracing starts
     * @return Duplication entity or null if the Duplication is too short to be
     * accepted.
     */
    private Duplication traceDuplication(LineMatchIndex matches, int rowNo, int colNo) {
        int currentExactChunkSize = 1; // first duplication line is always an Exact
        Coordinate next = getNextCoordinate(matches, rowNo, colNo, currentExactChunkSize);
        if (next == null && (params.getMinExactChunk() > 1 || params.getMinLength() > 1)) {
            return null;
        }

        CoordinateList coordinates = new CoordinateList();
        Coordinate start = new Coordinate(rowNo, colNo);
        coordinates.add(start);
        for (Coordinate current = next; current != null;
             current = getNextCoordinate(matches, current.getX(), current.getY(), currentExactChunkSize)) {
            Coordinate previous = coordinates.get(coordinates.size() - 1);
            /*
             * check that the duplication is not within the same entity, and the end of the
             * referenceCode has not reached the start of the dupCode
             */
            if (current.getX() < start.getY())
                coordinates.add(current);
            else
                continue;
            int dx = current.getX() - previous.getX();
            int dy = current.getY() - previous.getY();
            if (dx == 1 && dy == 1)
                currentExactChunkSize++;
            else
                currentExactChunkSize = 1;
        }
        if (currentExactChunkSize < params.getMinExactChunk()) {
            // remove coordinates representing the last exact chunk
            for (int i = 0; i < currentExactChunkSize; i++) {
                int index = coordinates.size() - 1;
                coordinates.remove(index);
            }
        }
        if (coordinates.size() > 0) {
            Coordinate end = coordinates.get(coordinates.size() - 1);
            // length considered the number of lines that form the duplication chain
            int lengthX = end.getX() - start.getX() + 1;
            int lengthY = end.getY() - start.getY() + 1;
            int length = lengthX <= lengthY ? lengthX : lengthY;
            if (length >= params.getMinLength())
                return makeDuplication(matches, coordinates, length);
        }
        return null;
    }

    /**
     * Makes a duplication entity starting from a list of coordinates
     *
     * @param coordinates
     * @return new Duplication entity
     */
    private Duplication makeDuplication(LineMatchIndex matches, CoordinateList coordinates, int length) {
        Duplication newDuplication;
        String signature = extractSignature(coordinates);
        DuplicationType type = extractType(signature);
        markCoordinates(matches, coordinates);
        /* create duplication */
        Coordinate start = coordinates.get(0);
        Coordinate end = coordinates.get(coordinates.size() - 1);

        MatrixLine referenceStart = matrixLines.get(start.getX());
        MatrixLine referenceEnd = matrixLines.get(end.getX());
        MatrixLine duplicateStart = matrixLines.get(start.getY());
        MatrixLine duplicateEnd = matrixLines.get(end.getY());
        CodeFragment referenceCode = new CodeFragment(referenceStart.getEntity(), referenceStart.getRealIndex(),
                referenceEnd.getRealIndex());
        CodeFragment duplicateCode = new CodeFragment(duplicateStart.getEntity(), duplicateStart.getRealIndex(),
                duplicateEnd.getRealIndex());
        newDuplication = new Duplication(referenceCode, duplicateCode, type, signature, length);
        newDuplication.matchedRanges(matchedRanges(coordinates, true), matchedRanges(coordinates, false));
        return newDuplication;
    }

    private int[] matchedRanges(CoordinateList coordinates, boolean reference) {
        java.util.List<Integer> ranges = new java.util.ArrayList<>();
        int start = -1, previous = -1;
        for (int i = 0; i < coordinates.size(); i++) {
            Coordinate coordinate = coordinates.get(i);
            int line = matrixLines.get(reference ? coordinate.getX() : coordinate.getY()).getRealIndex();
            if (start < 0) start = line;
            else if (line != previous + 1) { ranges.add(start); ranges.add(previous); start = line; }
            previous = line;
        }
        if (start >= 0) { ranges.add(start); ranges.add(previous); }
        return ranges.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Marks the used coordinates in the matrix
     *
     * @param coordinates The coordinates list
     */
    private void markCoordinates(LineMatchIndex matches, CoordinateList coordinates) {
        Coordinate runStart = coordinates.get(0);
        Coordinate previous = runStart;
        int size = coordinates.size();
        for (int i = 0; i < size; i++) {
            Coordinate current = coordinates.get(i);
            if (i > 0 && (current.getX() != previous.getX() + 1 || current.getY() != previous.getY() + 1)) {
                matches.markUsedRun(runStart.getX(), runStart.getY(), previous.getY());
                runStart = current;
            }
            // set the matrixLines involved as duplicated (for the statistics)
            matrixLines.get(current.getX()).setDuplicated();
            matrixLines.get(current.getY()).setDuplicated();
            previous = current;
        }
        matches.markUsedRun(runStart.getX(), runStart.getY(), previous.getY());
    }

    /**
     * Extracts the duplication type, from a given signature
     *
     * @param signature Duplication's signature
     * @return Duplication type
     */
    private DuplicationType extractType(String signature) {
        StringBuffer buffer = new StringBuffer(signature);
        int iModified = buffer.indexOf("M");
        int iDelete = buffer.indexOf("D");
        int iInsert = buffer.indexOf("I");
        if (iModified < 0 && iDelete < 0 && iInsert < 0)
            return DuplicationType.EXACT;
        if (iModified > -1 && iDelete < 0 && iInsert < 0)
            return DuplicationType.MODIFIED;
        if (iModified < 0 && iDelete > -1 && iInsert < 0)
            return DuplicationType.DELETE;
        if (iModified < 0 && iDelete < 0 && iInsert > -1)
            return DuplicationType.INSERT;
        return DuplicationType.COMPOSED;
    }

    /**
     * Extracts a duplicate signature starting from a list of Coordinates
     *
     * @param coordinates The list
     * @return The duplication signature
     */
    private String extractSignature(CoordinateList coordinates) {
        StringBuffer signature = new StringBuffer();
        int exactChunkSize = 1; /* duplicates always start from an exact line duplication */
        char separator = '.';
        for (int i = 1; i < coordinates.size(); i++) {
            Coordinate current = coordinates.get(i);
            Coordinate previous = coordinates.get(i - 1);

            int xBias = current.getX() - previous.getX() - 1;
            int yBias = current.getY() - previous.getY() - 1;

            if (xBias == yBias && xBias == 0) { /* exact */
                exactChunkSize++;
            } else { /* delete, insert or modified */
                signature.append("E" + exactChunkSize);
                exactChunkSize = 1;

                if (xBias == yBias && xBias > 0) { /* modified */
                    signature.append(separator + "M" + xBias + separator);
                } else if (xBias > 0) { /* delete */
                    signature.append(separator + "D" + xBias + separator);
                } else if (yBias > 0) {
                    signature.append(separator + "I" + yBias + separator);
                }
            }
        }
        signature.append("E" + exactChunkSize);
        return signature.toString();
    }

    /**
     * Having the entities (method bodies, files etc.) the method will create an
     * array of Strings with "clean" code (without the code that should be ignored).
     *
     * @return array of "clean" code
     */
    public MatrixLineList createMatrixLines() {
        long start = System.currentTimeMillis();
        matrixLines = new MatrixLineList();
        int noOfMatrixLinesBefore, noOfMatrixLinesAfter;
        for (int i = 0; i < entities.length; i++) {
            noOfMatrixLinesBefore = matrixLines.size();
            if (entities[i] == null) {
                System.out.println("null");
            }
            matrixLines.addAll(entityToMatrixLines(entities[i]));
            noOfMatrixLinesAfter = matrixLines.size();
            entities[i].setNoOfRelevantLines(noOfMatrixLinesAfter - noOfMatrixLinesBefore);
            setRelevantLinesForReferenceEntity(entities[i]);
        }
        long stop = System.currentTimeMillis();
        System.out.print("\nDUDE: Got " + matrixLines.size() + " lines of clean code in: ");
        System.out.println(TimeMeasurer.convertTimeToString(stop - start) + "\n");
        return matrixLines;
    }

    private void setRelevantLinesForReferenceEntity(Entity entity) {
        if (referenceEntity == null)
            return;
        IMethodEntity reference = referenceEntity;
        IMethodEntity crtEntity = (IMethodEntity) entity;

        if (reference.getMethod() == crtEntity.getMethod()) {
            reference.setNoOfRelevantLines(entity.getNoOfRelevantLines());
        }

    }

    /**
     * Filters the source code fragment
     *
     * @param bruteText Code unfiltered
     * @return clean code
     */
    private StringList cleanCode(StringList bruteText) {
        return DuplicationUtil.cleanCode(bruteText, params.isConsiderComments());
    }

    public int computeLinesOfCleanCode(String codeFragment) {
        StringList stringList = new StringList(codeFragment.split(SPLIT_STRING));
        StringList cleanCode = DuplicationUtil.cleanCode(stringList, false);
        int length = 0;
        for (int i = 0; i < cleanCode.size(); i++) {
            if (cleanCode.get(i).isEmpty())
                continue;
            length++;
        }
        return length;
    }

    /**
     * Cleans the code of a single entity (method body, file)
     *
     * @param entity The entity to work on
     * @return an array of "clean" code (no whitespaces etc.)
     */
    private MatrixLineList entityToMatrixLines(Entity entity) {
        StringList code = entity.getCode();
        numberOfRawLines += code.size();

        try {
            code = cleanCode(code);
        } catch (Throwable e) {
            e.printStackTrace();
        }

        /* create matrix lines */
        MatrixLineList matrixLines = new MatrixLineList();
        for (int i = 0; i < code.size(); i++) {
            if (code.get(i).length() > 0) {
                matrixLines.add(new MatrixLine(code.get(i), entity, i + 1));
            }
        }
        return matrixLines;
    }

    /**
     * *********************************** Statistical data retrievers
     * *************************************
     */

    public long getNumberOfRawLines() {
        return numberOfRawLines;
    }

    public long getNumberOfCleanLines() {
        if (matrixLines != null)
            return matrixLines.size();
        else
            return -1;
    }

    public int getNumberOfEntities() {
        if (entities != null)
            return entities.length;
        else
            return -1;
    }

    public long getNumberOfDots() {
        return numberOfDots;
    }

    public Duplication[] getSearchResults() {
        return duplicates.toArray();
    }

    public long getNumberOfDuplicatedLines() {
        return numberOfDuplicatedLines;
    }

    /**
     * Pentru eventuale date statistice
     *
     * @return
     */
    public int getMatrixLinesLength() {
        return matrixLines.size();
    }

    public Entity[] testGetEntities() {
        return entities;
    }

    // Observer interface
    public void attach(Observer observer) {
        observers.add(observer);
    }

    public void detach(Observer observer) {
        observers.remove(observer);
    }

    public void notifyObservers() {
        Iterator<Observer> iterator = observers.iterator();
        while (iterator.hasNext())
            iterator.next().getDuplication(this);
    }

    public void setParams(Parameters params) {
        this.params = params;
    }
}
