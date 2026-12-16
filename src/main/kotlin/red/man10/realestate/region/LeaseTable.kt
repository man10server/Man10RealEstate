package red.man10.realestate.region

import red.man10.realestate.Plugin
import red.man10.realestate.util.MySQLManager
import java.sql.ResultSet

/**
 * 貸し出し用の土地の設定と、借りられている状態を保存するleaseテーブル
 * 以前はregion.dataのJSONに入れていたが、列の長さ(256文字)が足りなくなるので分けた
 */
object LeaseTable {

    //このテーブルがない以前のバージョンからでも、そのまま更新できるようにする
    fun asyncCreateTable(){
        MySQLManager.mysqlQueue.add("CREATE TABLE IF NOT EXISTS lease (" +
                "region_id int NOT NULL PRIMARY KEY, " +
                "unit varchar(8) NOT NULL, " +
                "price double NOT NULL, " +
                "can_build tinyint(1) NOT NULL, " +
                "min_count int NOT NULL, " +
                "max_count int NOT NULL, " +
                "wait_count int NOT NULL, " +
                "max_user int NOT NULL, " +
                "leased_count int NOT NULL, " +
                "end_at bigint NULL);")
    }

    //土地IDごとの設定を読み込む。読み込めなかった場合はnullを返す
    fun load():Map<Int,Lease>?{
        val sql = MySQLManager(Plugin.plugin,"Man10RealEstate Loading")
        val rs = sql.query("SELECT * FROM lease;")
        if (rs == null){
            sql.close()
            return null
        }

        val loaded = HashMap<Int,Lease>()
        try {
            while (rs.next()){
                loaded[rs.getInt("region_id")] = read(rs)
            }
        }catch (e: Exception){
            //読めない行を飛ばすと、その土地が販売中の通常の土地として扱われてしまうので、全体を失敗にする
            Plugin.plugin.logger.severe("Failed to read the lease table: $e")
            return null
        }finally {
            rs.close()
            sql.close()
        }
        return loaded
    }

    private fun read(rs: ResultSet):Lease = Lease(
        unit = LeaseUnit.valueOf(rs.getString("unit")),
        price = rs.getDouble("price"),
        canBuild = rs.getBoolean("can_build"),
        minCount = rs.getInt("min_count"),
        maxCount = rs.getInt("max_count"),
        waitCount = rs.getInt("wait_count"),
        maxUser = rs.getInt("max_user"),
        leasedCount = rs.getInt("leased_count"),
        endAt = rs.getLong("end_at").takeUnless { rs.wasNull() }
    )

    fun asyncSave(regionId: Int,lease: Lease){
        MySQLManager.mysqlQueue.add("REPLACE INTO lease " +
                "(region_id, unit, price, can_build, min_count, max_count, wait_count, max_user, leased_count, end_at) " +
                "VALUES ($regionId, '${lease.unit.name}', ${lease.price}, ${if (lease.canBuild) 1 else 0}, " +
                "${lease.minCount}, ${lease.maxCount}, ${lease.waitCount}, ${lease.maxUser}, " +
                "${lease.leasedCount}, ${lease.endAt?:"NULL"});")
    }

    fun asyncDelete(regionId: Int){
        MySQLManager.mysqlQueue.add("DELETE FROM lease WHERE region_id = $regionId;")
    }
}
