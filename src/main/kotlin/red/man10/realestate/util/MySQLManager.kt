package red.man10.realestate.util

import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin

import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.logging.Level

/**
 * Created by takatronix on 2017/03/05.
 */


class MySQLManager(private val plugin: JavaPlugin, private val conName: String) {

    var debugMode: Boolean? = false
    private var HOST: String? = null
    private var DB: String? = null
    private var USER: String? = null
    private var PASS: String? = null
    private var PORT: String? = null
    internal var connected = false
    private var st: Statement? = null
    private var con: Connection? = null
    private var MySQL: MySQLFunc? = null

    init {
        this.connected = false
        loadConfig()

        this.connected = Connect(HOST, DB, USER, PASS, PORT)!!

        if (!this.connected) {
            plugin.logger.info("Unable to establish a MySQL connection.")
        }
    }

    /////////////////////////////////
    //       設定ファイル読み込み
    /////////////////////////////////
    fun loadConfig() {
        //   plugin.getLogger().info("MYSQL Config loading");
        plugin.reloadConfig()
        HOST = plugin.config.getString("mysql.host")
        USER = plugin.config.getString("mysql.user")
        PASS = plugin.config.getString("mysql.pass")
        PORT = plugin.config.getString("mysql.port")
        DB = plugin.config.getString("mysql.db")
        plugin.getLogger().info("Config loaded  ${HOST} / ${USER}")

    }

    fun commit() {
        try {
            this.con!!.commit()
        } catch (e: Exception) {

        }

    }

    ////////////////////////////////
    //       接続
    ////////////////////////////////
    fun Connect(host: String?, db: String?, user: String?, pass: String?, port: String?): Boolean? {
        this.HOST = host
        this.DB = db
        this.USER = user
        this.PASS = pass
        this.MySQL = MySQLFunc(host!!, db!!, user!!, pass!!, port!!)
        this.con = this.MySQL?.open()
        if (this.con == null) {
            Bukkit.getLogger().info("failed to open MYSQL")
            return false
        }

        try {
            this.st = this.con!!.createStatement()
            this.connected = true
            this.plugin.logger.info("[" + this.conName + "] Connected to the database.")
        } catch (e: Exception) {
            this.connected = false
            this.plugin.logger.info("[" + this.conName + "] Could not connect to the database ${e.message}")
        }

        this.MySQL!!.close(this.con)
        return java.lang.Boolean.valueOf(this.connected)
    }

    ////////////////////////////////
    //     行数を数える
    ////////////////////////////////
    fun countRows(table: String): Int {
        var count = 0
        val set = this.query(String.format("SELECT * FROM %s", *arrayOf<Any>(table)))

        try {
            while (set!!.next()) {
                ++count
            }
        } catch (var5: SQLException) {
            Bukkit.getLogger().log(Level.SEVERE, "Could not select all rows from table: " + table + ", error: " + var5.errorCode)
        }

        return count
    }

    ////////////////////////////////
    //     レコード数
    ////////////////////////////////
    fun count(table: String): Int {
        var ret = 0
        val set = this.query(String.format("SELECT count(*) from %s", table))

        try {
            ret = set!!.getInt("count(*)")

        } catch (var5: SQLException) {
            Bukkit.getLogger().log(Level.SEVERE, "Could not select all rows from table: " + table + ", error: " + var5.errorCode)
            return -1
        }

        return ret
    }

    ////////////////////////////////
    //      実行
    ////////////////////////////////
    fun execute(query: String): Boolean {
        return tryExecute(query) == ExecuteResult.SUCCESS
    }

    private fun tryExecute(query: String): ExecuteResult {
        this.MySQL = MySQLFunc(this.HOST!!, this.DB!!, this.USER!!, this.PASS!!, this.PORT!!)
        this.con = this.MySQL!!.open()
        if (this.con == null) {
            Bukkit.getLogger().info("failed to open MYSQL")
            return ExecuteResult.RETRYABLE_ERROR
        }
        var ret = ExecuteResult.SUCCESS
        if (debugMode!!) {
            plugin.logger.info("query:$query")
        }

        try {
            this.st = this.con!!.createStatement()
            this.st!!.execute(query)
        } catch (var3: SQLException) {
            this.plugin.logger.info("[" + this.conName + "] Error executing statement: " + var3.errorCode + ":" + var3.message)
            this.plugin.logger.info(query)
            ret = if (isRetryable(var3)) ExecuteResult.RETRYABLE_ERROR else ExecuteResult.SQL_ERROR

        }

        this.close()
        return ret
    }

    ////////////////////////////////
    //      INSERTして採番されたIDを返す(失敗した場合はnull)
    ////////////////////////////////
    fun insert(query: String): Int? {
        this.MySQL = MySQLFunc(this.HOST!!, this.DB!!, this.USER!!, this.PASS!!, this.PORT!!)
        this.con = this.MySQL!!.open()?:return null

        return try {
            this.st = this.con!!.createStatement()
            this.st!!.executeUpdate(query, Statement.RETURN_GENERATED_KEYS)
            val keys = this.st!!.generatedKeys
            if (keys.next()) keys.getInt(1) else null
        } catch (e: SQLException) {
            this.plugin.logger.severe("[" + this.conName + "] Error executing insert: " + e.errorCode + ":" + e.message)
            this.plugin.logger.severe(query)
            null
        } finally {
            this.close()
        }
    }

    ////////////////////////////////
    //      クエリ
    ////////////////////////////////
    /**
     * プレイヤーが入力した文字列などは、queryに直接書かず、?の位置にparamsで渡す。
     * そのまま書くと、入力した文字列がSQLの一部として実行されてしまう
     */
    fun query(query: String, vararg params: Any?): ResultSet? {
        this.MySQL = MySQLFunc(this.HOST!!, this.DB!!, this.USER!!, this.PASS!!, this.PORT!!)
        this.con = this.MySQL!!.open()
        var rs: ResultSet? = null
        if (this.con == null) {
            Bukkit.getLogger().info("failed to open MYSQL")
            return rs
        }

        if (debugMode!!) {
            plugin.logger.info("[DEBUG] query:$query")
        }

        try {
            val st = this.con!!.prepareStatement(query)
            this.st = st
            params.forEachIndexed { i, param -> st.setObject(i + 1, param) }
            rs = st.executeQuery()
        } catch (var4: SQLException) {
            this.plugin.logger.info("[" + this.conName + "] Error executing query: " + var4.errorCode)
            this.plugin.logger.info(query)
        }

        //        this.close();

        return rs
    }


    fun close() {

        try {
            this.st?.close()
            this.con?.close()
            this.MySQL?.close(this.con)

        } catch (var4: SQLException) {
        }

    }

    private enum class ExecuteResult{
        SUCCESS,
        RETRYABLE_ERROR,//接続エラーなど、同じクエリを再送すれば成功する可能性があるもの
        SQL_ERROR//構文エラーなど、再送しても成功しないもの
    }

    companion object{

        private const val MAX_RETRY_SECONDS = 30L

        //キューにクエリを入れる
        val mysqlQueue = LinkedBlockingQueue<String>()

        //awaitQueue()がキューに入れる目印。キューの処理が目印まで進んだら、対応するラッチで待っている側に知らせる
        private val queueMarkers = ConcurrentHashMap<String,CountDownLatch>()

        //停止処理に入ったことをキューのスレッドに知らせる
        private val stopSignal = CountDownLatch(1)
        private var queueThread : Thread? = null
        @Volatile private var processingQuery : String? = null

        ////////////////////////
        //dbのクエリキュー
        ////////////////////////
        fun mysqlQueue(plugin:JavaPlugin){

            queueThread = Thread{
                val sql = MySQLManager(plugin,"man10RealEstate Queue")
                try{
                    while (true){
                        val take = mysqlQueue.take()
                        val marker = queueMarkers.remove(take)
                        if (marker != null){
                            marker.countDown()
                            continue
                        }
                        processingQuery = take
                        executeWithRetry(plugin,sql,take)
                        processingQuery = null
                    }
                }catch (e:InterruptedException){
                }

            }.also { it.start() }

        }

        //後のクエリは前のクエリが反映されている前提なので、接続エラーの間は次に進まずに同じクエリを繰り返す
        private fun executeWithRetry(plugin: JavaPlugin,sql: MySQLManager,query: String){
            var waitSeconds = 1L
            while (sql.tryExecute(query) == ExecuteResult.RETRYABLE_ERROR){
                plugin.logger.warning("Failed to write to the database. Retrying. (waiting queries: ${mysqlQueue.size + 1})")
                //停止処理中は待ち時間を延ばさず、1秒ごとに再試行する
                if (stopSignal.await(waitSeconds,TimeUnit.SECONDS)){
                    Thread.sleep(1000)
                }
                waitSeconds = (waitSeconds*2).coerceAtMost(MAX_RETRY_SECONDS)
            }
        }

        //08:接続エラー 40:デッドロックなどによるロールバック 1205:ロック待ちのタイムアウト
        private fun isRetryable(e: SQLException): Boolean{
            val state = e.sqlState?:""
            return state.startsWith("08") || state.startsWith("40") || e.errorCode == 1205
        }

        /**
         * 呼び出した時点でキューにあるクエリが全て処理されるまで待つ
         * @return 時間内に終わらなかった場合はfalse
         */
        fun awaitQueue(timeoutSeconds: Long): Boolean{
            val marker = "flush:${UUID.randomUUID()}"
            val latch = CountDownLatch(1)
            queueMarkers[marker] = latch
            mysqlQueue.add(marker)
            return latch.await(timeoutSeconds,TimeUnit.SECONDS)
        }

        /**
         * キューに残っているクエリを書き込んでから止める
         * 書き込めなかったクエリは、後から手動で実行できるようにログに残す
         */
        fun stopQueue(plugin: JavaPlugin,timeoutSeconds: Long){
            stopSignal.countDown()
            val flushed = awaitQueue(timeoutSeconds)
            queueThread?.interrupt()
            if (flushed)return

            val unwritten = listOfNotNull(processingQuery) + mysqlQueue.filter { !queueMarkers.containsKey(it) }
            plugin.logger.severe("${unwritten.size} queries could not be written to the database. Run them manually:")
            unwritten.forEach { plugin.logger.severe(it) }
        }

        fun escapeStringForMySQL(s: String): String {
            return s.replace("\\", "\\\\")
                .replace("\b", "\\b")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t")
                .replace("\\x1A", "\\Z")
                .replace("\\x00", "\\0")
                .replace("'", "\\'")
                .replace("\"", "\\\"")
        }

    }
}