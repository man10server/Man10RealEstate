/*
    Author forest611,takatronix
 */


package red.man10.realestate

import org.bukkit.Bukkit
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10bank.BankAPI
import red.man10.realestate.region.*
import red.man10.realestate.region.user.User
import red.man10.realestate.util.Logger
import red.man10.realestate.util.MenuFramework
import red.man10.realestate.util.MySQLManager
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level


class Plugin : JavaPlugin(), Listener {

    companion object{

        lateinit var bank : BankAPI
        lateinit var vault : VaultManager
        lateinit var plugin: Plugin

        val async = Executors.newSingleThreadExecutor()

        const val WAND_NAME = "範囲指定ワンド"
        const val prefix = "[§5Man10RealEstate§f]"

        //保護を無効にするワールド
        var disableWorld = mutableListOf<String>()

        var serverName = "paper"
        var penalty = 2.5 //税金の支払いに失敗した時のペナルティ
        var taxPeriodEndDay = 10 //月の納税を徴収する最終日(10なら毎月1日〜10日)。過ぎたら、徴収できていない分はその月は徴収しない
        var limitDayOfMonth = 15 //滞納した時に、次に支払いを求める日付(15ならn月15日に)

        var ownableCityNum=-1 //住める都市の数

        //ItemFrameProtector(任意導入)が読み込まれているか
        fun isIFPEnabled(): Boolean = Bukkit.getPluginManager().getPlugin("ItemFrameProtector") != null

        private var payTax = true

        var supportedProxy = false
        var otherMREServers = listOf<String>()

        private const val LOAD_RETRY_SECONDS = 30L
        private const val LEASE_CHECK_SECONDS = 10L
        private val isLoadRetryScheduled = AtomicBoolean(false)

        fun loadRegionsAndUsers(){
            Region.asyncLoad()
            User.asyncLoad()
            LeaseHistory.asyncLoad()
        }

        //読み込みに失敗した時に、時間をおいてもう一度読み込む。成功するまでは前回読み込んだデータを使い続ける
        fun scheduleLoadRetry(target: String){
            if (!plugin.isEnabled)return
            if (!isLoadRetryScheduled.compareAndSet(false,true))return
            plugin.logger.severe("Failed to load $target. Retrying in $LOAD_RETRY_SECONDS seconds.")
            Bukkit.getScheduler().runTaskLater(plugin, Runnable {
                isLoadRetryScheduled.set(false)
                loadRegionsAndUsers()
            }, LOAD_RETRY_SECONDS*20)
        }
    }

    private val stopSignal = CountDownLatch(1)
    private lateinit var dailyThread: Thread

    override fun onEnable() { // Plugin startup logic
        if (supportedProxy()){
            server.messenger.registerOutgoingPluginChannel(this, "BungeeCord")
            server.pluginManager.registerEvents(ProxyTeleport,this)
            supportedProxy = true
        }

        saveDefaultConfig()

        vault = VaultManager(this)
        bank = BankAPI(this)
        plugin = this
        MenuFramework.setup(this)

        server.pluginManager.registerEvents(this, this)
        server.pluginManager.registerEvents(Event, this)
        server.pluginManager.registerEvents(BorderEvent, this)
        server.pluginManager.registerEvents(MenuFramework.MenuListener,this)

        getCommand("mre")!!.setExecutor(Command)
        getCommand("mreop")!!.setExecutor(Command)

        loadConfig()

        //ItemFrameProtectorは任意導入。導入されている時のみ額縁保護を有効にする
        if (isIFPEnabled()){
            server.pluginManager.registerEvents(IFPEvent, this)
            logger.info("ItemFrameProtector連携を有効にしました")
        }else{
            logger.info("ItemFrameProtectorが見つからないため額縁保護を無効にしました")
        }

        MySQLManager.mysqlQueue(this)

        Logger.logger("プラグイン起動")

        LeaseTable.asyncCreateTable()
        LeaseHistory.asyncCreateTable()
        City.asyncLoad()
        loadRegionsAndUsers()


        runDailyTask()

        //土地を借りる処理や読み込みと重ならないように、それらと同じスレッドで行う
        server.scheduler.runTaskTimer(this, Runnable {
            async.execute { Region.endExpiredLeases() }
        }, LEASE_CHECK_SECONDS*20, LEASE_CHECK_SECONDS*20)
    }

    override fun onDisable() { // Plugin shutdown logic
        stopSignal.countDown()
        //Man10Bankが停止する前に、徴収中の1件が終わるのを待つ
        if (::dailyThread.isInitialized)dailyThread.join(TimeUnit.SECONDS.toMillis(10))
        Logger.logger("プラグイン終了")
        async.shutdown()
        //実行中の処理が終わり際に保存クエリを追加することがあるので、キューを止める前に待つ
        async.awaitTermination(5,TimeUnit.SECONDS)
        MySQLManager.stopQueue(this,10)
    }


    fun loadConfig(){
        reloadConfig()

        disableWorld = config.getStringList("disableWorld")
        serverName = config.getString("server","paper")!!
        penalty = config.getDouble("penalty",2.5)
        Event.maxContainers = config.getInt("containerAmount",24)
        payTax = config.getBoolean("taxTimer",true)
        saveResource("config.yml", false)
        ownableCityNum=config.getInt("ownableCityNum",-1)
        otherMREServers=config.getStringList("otherMREServers")
    }

    private fun supportedProxy(): Boolean{
        val spigotConfig = server.spigot().spigotConfig
        val paperConfig = server.spigot().paperConfig
        if (spigotConfig.getBoolean("settings.bungeecord", false)){
            return true
        }
        if (paperConfig.getBoolean("proxies.velocity.enabled", false)) {
            return true
        }

        return false
    }

    //このサーバーの土地のうち、支払い周期(0:月 1:週 2:日)が一致するものの賃料を徴収する
    private fun payRent(span:Int){
        Region.regionMap.values.filter { it.span == span && it.server == serverName }.forEach {
            try {
                it.payRent()
            }catch (e:Exception){
                logger.log(Level.SEVERE,"Failed to charge rent for region ${it.id}",e)
            }
        }
    }

    private fun runDailyTask(){

        dailyThread = Thread{

            var lastDay = LocalDateTime.now()
            var lastMonth = LocalDateTime.now()

            //interruptで止めると支払いが途中で切れることがあるので、1分ごとの待機中にだけ止まるようにする
            while (!stopSignal.await(1,TimeUnit.MINUTES)){

                val now = LocalDateTime.now()
                val isChangeDay = lastDay.dayOfYear != now.dayOfYear
                val isChangeMonth = lastMonth.month != now.month

                //日変更
                if (isChangeDay){
                    Logger.logger("日付の変更を検知")
                    lastDay = LocalDateTime.now()
                    payRent(2)

                    //Bankエラーで保留中の土地を毎日リトライ(支払日以降に発生するため自然に支払日以降のみ動作)
                    if (payTax){
                        if (MonthlyTax.isTaxPeriod(now.dayOfMonth))City.payTax(Region.TaxStatus.ERROR)
                        City.payTaxFromWarnRegion(Region.TaxStatus.WARN_ERROR)
                    }
                }

                //週変更(月曜日)
                if (isChangeDay && now.dayOfWeek == DayOfWeek.MONDAY){
                    Logger.logger("週の変更を検知")
                    payRent(1)
                }

                //月変更
                if (isChangeMonth){
                    Logger.logger("月の変更を検知")
                    lastMonth = LocalDateTime.now()
                    payRent(0)
                }

                try {
                    MonthlyTax.collectIfDue(payTax){ stopSignal.count == 0L }
                }catch (e:Exception){
                    logger.log(Level.SEVERE,"Failed to collect the monthly tax",e)
                }
            }
        }
        dailyThread.start()

    }

}