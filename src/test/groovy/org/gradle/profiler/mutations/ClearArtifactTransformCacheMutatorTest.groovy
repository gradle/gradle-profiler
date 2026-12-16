package org.gradle.profiler.mutations

class ClearArtifactTransformCacheMutatorTest extends AbstractMutatorTest {

    def "removes directories with transforms prefix"() {
        def userHome = tmpDir.newFolder()
        def cachesDir = new File(userHome, "caches")
        cachesDir.mkdirs()
        def file = new File(cachesDir, "transforms-1")
        file.text = "a file"
        def dir = new File(cachesDir, "transforms-2/files-1/thing")
        dir.mkdirs()
        def ignored1 = new File(cachesDir, "keep-me/files-1/thing")
        ignored1.mkdirs()
        def ignored2 = new File(cachesDir, "transforms/files-1/thing")
        ignored2.mkdirs()

        when:
        def mutator = new ClearArtifactTransformCacheMutator(userHome, AbstractScheduledMutator.Schedule.BUILD)
        mutator.beforeBuild(buildContext)

        then:
        file.file
        !dir.exists()
        ignored1.directory
        ignored2.directory
    }

    def "removes per-version transforms directories"() {
        def userHome = tmpDir.newFolder()
        def cachesDir = new File(userHome, "caches")
        def versionedTransforms1 = new File(cachesDir, "8.13/transforms/files-2/thing")
        versionedTransforms1.mkdirs()
        def versionedTransforms2 = new File(cachesDir, "9.0/transforms")
        versionedTransforms2.mkdirs()
        def snapshotTransforms = new File(cachesDir, "9.10.0-20261026155629+0000/transforms/files-2/thing")
        snapshotTransforms.mkdirs()
        def rcTransforms = new File(cachesDir, "9.9.0-rc-1/transforms")
        rcTransforms.mkdirs()
        def milestoneTransforms = new File(cachesDir, "9.9.0-milestone-2/transforms")
        milestoneTransforms.mkdirs()
        def keptVersionDirEntry = new File(cachesDir, "8.13/modules-2")
        keptVersionDirEntry.mkdirs()
        def keptOtherCacheDirEntry = new File(cachesDir, "journal-1")
        keptOtherCacheDirEntry.mkdirs()
        def keptNonVersionDir = new File(cachesDir, "transforms/files-1/thing")
        keptNonVersionDir.mkdirs()

        when:
        def mutator = new ClearArtifactTransformCacheMutator(userHome, AbstractScheduledMutator.Schedule.BUILD)
        mutator.beforeBuild(buildContext)

        then:
        !new File(cachesDir, "8.13/transforms").exists()
        !new File(cachesDir, "9.0/transforms").exists()
        !new File(cachesDir, "9.10.0-20261026155629+0000/transforms").exists()
        !new File(cachesDir, "9.9.0-rc-1/transforms").exists()
        !new File(cachesDir, "9.9.0-milestone-2/transforms").exists()
        keptVersionDirEntry.directory
        keptOtherCacheDirEntry.directory
        keptNonVersionDir.directory
    }
}
