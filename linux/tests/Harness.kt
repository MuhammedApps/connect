// Android ağ çekirdeğini JVM'de çalıştıran test istemcisi (komutlar stdin'den).
import com.muhammedapps.connect.core.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread

fun say(vararg parts: Any) {
    println(parts.joinToString("\t"))
    System.out.flush()
}

fun main(args: Array<String>) {
    val port = args[0].toInt()
    val dir = File(args[1]).apply { mkdirs() }
    val pairs = File(dir, "paired.txt")
    val store = object : PairStore {
        fun all() = if (pairs.exists()) pairs.readLines().toSet() else emptySet()
        override fun isPaired(fingerprint: String) = fingerprint in all()
        override fun add(fingerprint: String, name: String) =
            pairs.writeText((all() + fingerprint).joinToString("\n"))
        override fun remove(fingerprint: String) =
            pairs.writeText((all() - fingerprint).joinToString("\n"))
    }
    val listener = object : SessionListener {
        override fun onState(session: Session) =
            say("state", session.ready, session.paired, session.closed)
        override fun onPairCode(session: Session, code: String) = say("code", code)
        override fun onMessage(session: Session, message: JSONObject) = say("msg", message)
        override fun onFileOffer(session: Session, name: String, size: Long): FileSink {
            val target = File(dir, "recv-" + File(name).name)
            val buffer = ByteArrayOutputStream()
            return object : FileSink {
                override val stream = buffer
                override fun commit() = target.writeBytes(buffer.toByteArray())
                override fun abort() {}
            }
        }
        override fun onFileResult(session: Session, name: String, ok: Boolean,
                                  sending: Boolean, error: String) =
            say("file", name, ok, sending, error)
    }
    val session = Session(Identity.load(dir), "test-phone", "Test Telefonu", store,
        "127.0.0.1", port, listener)
    val runner = thread { session.run() }
    thread(isDaemon = true) {
        while (true) {
            val line = readLine() ?: break
            val (command, value) = (line.split(" ", limit = 2) + "").take(2)
            when (command) {
                "pair" -> session.requestPair()
                "confirm" -> session.confirmPair()
                "send" -> session.send(JSONObject(value))
                "file" -> thread {
                    val file = File(value)
                    file.inputStream().use { session.sendFile(file.name, file.length(), it) }
                }
                "close" -> session.close()
            }
        }
        session.close()
    }
    runner.join()
}
