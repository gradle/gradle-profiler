package org.gradle.trace.heapdump

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path

class HeapDumpTest extends Specification {
    @TempDir
    Path tempDir

    def "starts numbering at 1 when no dump files exist"() {
        given:
        def base = tempDir.resolve("9.3.1").toString()

        expect:
        HeapDump.HeapDumpService.nextDumpFileBase(base) == "${base}-heap-1"
    }

    def "skips indices that already have an hprof or jmap file"() {
        given:
        def base = tempDir.resolve("9.3.1").toString()
        new File("${base}-heap-1.hprof").createNewFile()
        new File("${base}-heap-1.jmap").createNewFile()
        new File("${base}-heap-2.hprof").createNewFile()
        new File("${base}-heap-3.jmap").createNewFile()

        expect:
        HeapDump.HeapDumpService.nextDumpFileBase(base) == "${base}-heap-4"
    }

    def "numbers independently per base file path"() {
        given:
        def firstBase = tempDir.resolve("scenario-a").toString()
        def secondBase = tempDir.resolve("scenario-b").toString()
        new File("${firstBase}-heap-1.hprof").createNewFile()

        expect:
        HeapDump.HeapDumpService.nextDumpFileBase(firstBase) == "${firstBase}-heap-2"
        HeapDump.HeapDumpService.nextDumpFileBase(secondBase) == "${secondBase}-heap-1"
    }

    def "returns index 1 when parent directory does not exist yet"() {
        given:
        def base = tempDir.resolve("nested/dir/9.3.1").toString()

        expect:
        HeapDump.HeapDumpService.nextDumpFileBase(base) == "${base}-heap-1"
    }
}
