package red.man10.realestate.region

import red.man10.realestate.Plugin
import red.man10.realestate.util.MySQLManager
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * 貸し出し用の土地を、誰がいつ返却したかの記録。同じ人が続けて借りられないようにするために使う
 * 間に他の人が借りても判定できるように、土地ごとに、借りた人全員の最後の返却日時を残す
 */
object LeaseHistory {

    //値は返却日時(エポックミリ秒)
    private val returnedAtMap = ConcurrentHashMap<Pair<UUID,Int>,Long>()

    //このテーブルがない以前のバージョンからでも、そのまま更新できるようにする
    fun asyncCreateTable(){
        MySQLManager.mysqlQueue.add("CREATE TABLE IF NOT EXISTS lease_history (" +
                "region_id int NOT NULL, " +
                "uuid varchar(36) NOT NULL, " +
                "returned_at bigint NOT NULL, " +
                "PRIMARY KEY (region_id, uuid));")
    }

    fun asyncLoad(){
        Plugin.async.execute {
            //土地の読み込みは同じスレッドで先に終わっている。失敗していた場合は、その再試行で記録も読み込まれる
            if (!Region.finishLoading.get())return@execute

            val sql = MySQLManager(Plugin.plugin,"Man10RealEstate")
            val rs = sql.query("SELECT * FROM lease_history;")
            if (rs == null){
                Plugin.scheduleLoadRetry("lease history")
                return@execute
            }

            val loaded = HashMap<Pair<UUID,Int>,Long>()
            while (rs.next()){
                loaded[Pair(UUID.fromString(rs.getString("uuid")),rs.getInt("region_id"))] = rs.getLong("returned_at")
            }

            rs.close()
            sql.close()

            returnedAtMap.keys.retainAll(loaded.keys)
            returnedAtMap.putAll(loaded)
        }
    }

    //最後に返却した日時(エポックミリ秒)。一度も借りていない場合はnull
    fun returnedAt(uuid: UUID,regionId: Int):Long? = returnedAtMap[Pair(uuid,regionId)]

    fun asyncSave(uuid: UUID,regionId: Int,returnedAt: Long){
        returnedAtMap[Pair(uuid,regionId)] = returnedAt
        MySQLManager.mysqlQueue.add("REPLACE INTO lease_history (region_id, uuid, returned_at) " +
                "VALUES ($regionId, '${uuid}', $returnedAt);")
    }

    fun asyncDeleteAll(regionId: Int){
        returnedAtMap.keys.removeIf { it.second == regionId }
        MySQLManager.mysqlQueue.add("DELETE FROM lease_history WHERE region_id = $regionId;")
    }
}
