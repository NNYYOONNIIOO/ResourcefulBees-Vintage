import org.apache.tools.ant.DirectoryScanner
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer

// Run the production doLast closures with an isolated buildDir and resolve their recipe copy specs.
// This is a resource replay, not a Gradle task invocation or an emulation of the Forge registry.
class Sources {
    File root
    List includes = []
    List excludes = []
    String destination = ''

    void include(Object... patterns) { includes.addAll(patterns.toList().flatten()*.toString()) }
    void exclude(Object... patterns) { excludes.addAll(patterns.toList().flatten()*.toString()) }
    void into(Object path) { destination = path.toString() }

    List<String> paths() {
        if (!root.exists()) return []
        if (root.isFile()) {
            assert includes.empty && excludes.empty
            return [root.name]
        }
        def scanner = new DirectoryScanner(basedir: root, excludes: excludes as String[])
        if (!includes.empty) scanner.setIncludes(includes as String[])
        scanner.scan()
        scanner.includedFiles.collect { it.replace('\\', '/') }.sort()
    }

    File at(String name) { root.isFile() ? root : new File(root, name) }
    Set<File> getFiles() { paths().collect { at(it) } as Set }
    void visit(Closure visitor) {
        paths().each { visitor([directory: false, relativePath: [pathString: it], file: at(it)]) }
    }
}

class TaskMetadata {
    TaskMetadata files(Object... ignored) { this }
    TaskMetadata file(Object ignored) { this }
    TaskMetadata dirs(Object... ignored) { this }
    TaskMetadata dir(Object ignored) { this }
    void withPathSensitivity(Object ignored) {}
}

class AssetTask {
    final TaskMetadata inputs = new TaskMetadata()
    final TaskMetadata outputs = new TaskMetadata()
    Closure action
    void doLast(Closure body) { action = body }
}

abstract class ResourceReplay extends Script {
    final Map<String, AssetTask> generators = [:]
    final Set<String> dependencies = [] as Set
    final List<Sources> copies = []

    static void configure(Object delegate, Closure body) {
        body.delegate = delegate
        body.resolveStrategy = Closure.DELEGATE_FIRST
        body.call()
    }

    File file(String path) { new File((File) binding.repo, path) }
    Object files(Object... args) { args }
    Sources fileTree(File root, Closure body) {
        def tree = new Sources(root: root)
        configure(tree, body)
        tree
    }
    Object methodMissing(String name, Object args) {
        if (!name.startsWith('generateLegacy') || args.length != 1 || !(args[0] instanceof Closure)) {
            throw new MissingMethodException(name, getClass(), args as Object[])
        }
        assert !generators.containsKey(name)
        def task = new AssetTask()
        configure(task, args[0])
        generators[name] = task
        binding.setVariable(name, name)
        name
    }
    void task(String ignored) {}
    void processResources(Closure body) { body.call() }
    void dependsOn(String name) { dependencies.add(name) }
    void from(Object source, Closure body) {
        def tree = source instanceof Sources ? source : new Sources(root: source as File)
        configure(tree, body)
        copies.add(tree)
    }
}

assert args.size() == 2: 'Usage: replay.groovy REPO EXCLUSIVE_SCRATCH'
def repo = new File(args[0]).canonicalFile
def scratch = new File(args[1]).canonicalFile
def build = new File(scratch, 'build')
def projection = new File(scratch, 'projection')
assert !build.exists() && !projection.exists(): 'Use fresh scratch output paths'
def compiler = new CompilerConfiguration(scriptBaseClass: ResourceReplay.name)
compiler.addCompilationCustomizers(new ImportCustomizer().addImports('org.gradle.api.GradleException', 'org.gradle.api.tasks.PathSensitivity'))
def binding = new Binding(repo: repo, buildDir: build)
def script = new GroovyShell(ResourceReplay.classLoader, binding, compiler).parse(new File(repo, 'gradle/legacy-content.gradle').getText('UTF-8'), 'LegacyContent.groovy')
script.run()
script.dependencies.each { name ->
    assert script.generators[name]?.action: "Missing generator ${name}"
    script.generators[name].action.call()
}

String recipes = 'assets/resourcefulbees/recipes/'
def staticRecipes = new Sources(root: new File(repo, 'src/main/resources/' + recipes), destination: recipes)
def emitted = [] as Set
(script.copies + staticRecipes).each { source ->
    if (!(recipes.startsWith(source.destination + '/') || source.destination.startsWith('assets/resourcefulbees'))) return
    source.paths().each { name ->
        String relative = source.destination.replaceAll('/+$', '') + '/' + name
        if (relative.startsWith(recipes) && relative.endsWith('.json')) {
            assert emitted.add(relative): "Duplicate resource ${relative}"
            def dest = new File(projection, relative)
            dest.parentFile.mkdirs()
            dest.bytes = source.at(name).bytes
        }
    }
}
println "Replayed ${script.dependencies.size()} production generators; projected ${emitted.size()} ordinary recipe assets."
