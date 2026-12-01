import io.github.mikeyphw.instadmx.media.runMediaReliabilityChecks

fun main() {
    val count = runMediaReliabilityChecks()
    check(count == 13)
    println("PASS: $count media reliability scenarios")
}
