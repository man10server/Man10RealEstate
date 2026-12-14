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
    fun query(query: String): ResultSet? {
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
            this.st = this.con!!.createStatement()
            rs = this.st!!.executeQuery(query)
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
        RETRYABLE_ERROR,
        SQL_ERROR
    }

    companion object{

        private const val MAX_RETRY_SECONDS = 30L

        //キューにクエリを入れる
        val mysqlQueue = LinkedBlockingQueue<String>()

        private val queueMarkers = ConcurrentHashMap<String,CountDownLatch>()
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

        //Later queries depend on earlier ones, so the queue waits here instead of skipping ahead.
        private fun executeWithRetry(plugin: JavaPlugin,sql: MySQLManager,query: String){
            var delay = 1L
            while (sql.tryExecute(query) == ExecuteResult.RETRYABLE_ERROR){
                plugin.logger.warning("Failed to write to the database. Retrying. (waiting queries: ${mysqlQueue.size + 1})")
                if (stopSignal.await(delay,TimeUnit.SECONDS)){
                    Thread.sleep(1000)
                }
                delay = (delay*2).coerceAtMost(MAX_RETRY_SECONDS)
            }
        }

        //08: connection error, 40: rollback such as deadlock, 1205: lock wait timeout
        private fun isRetryable(e: SQLException): Boolean{
            val state = e.sqlState?:""
            return state.startsWith("08") || state.startsWith("40") || e.errorCode == 1205
        }

        /**
         * Waits until every query queued before this call has been processed.
         */
        fun awaitQueue(timeoutSeconds: Long): Boolean{
            val marker = "flush:${UUID.randomUUID()}"
            val latch = CountDownLatch(1)
            queueMarkers[marker] = latch
            mysqlQueue.add(marker)
            return latch.await(timeoutSeconds,TimeUnit.SECONDS)
        }

        fun stopQueue(plugin: JavaPlugin,timeoutSeconds: Long){
            stopSignal.countDown()
            val flushed = awaitQueue(timeoutSeconds)
            queueThread?.interrupt()
            if (flushed)return

            val rest = listOfNotNull(processingQuery) + mysqlQueue.filter { !queueMarkers.containsKey(it) }
            plugin.logger.severe("${rest.size} queries could not be written to the database. Run them manually:")
            rest.forEach { plugin.logger.severe(it) }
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