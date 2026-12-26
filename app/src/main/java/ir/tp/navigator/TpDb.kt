
package ir.tp.navigator

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TpPoint(
    val id: Long,
    val code: String,
    val name: String,
    val city: String,
    val type: String,
    val status: String,
    val lat: Double,
    val lon: Double
)

data class Measurement(
    val date: String,
    val potential: String,
    val electrode: String,
    val note: String
)

data class ImportLog(
    val time: String,
    val total: Int,
    val inserted: Int,
    val duplicates: Int,
    val invalid: Int
)

class TpDb(context: Context) :
    SQLiteOpenHelper(context, "tp_navigator.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {

        db.execSQL(
            """
            CREATE TABLE points(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                code TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL DEFAULT '',
                city TEXT NOT NULL DEFAULT '',
                type TEXT NOT NULL DEFAULT 'tp',
                status TEXT NOT NULL DEFAULT '',
                lat REAL NOT NULL,
                lon REAL NOT NULL,
                created_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_points_code ON points(code)")
        db.execSQL("CREATE INDEX idx_points_identity ON points(code,lat,lon)")
        db.execSQL("CREATE INDEX idx_points_name ON points(name)")
        db.execSQL("CREATE INDEX idx_points_city ON points(city)")
        db.execSQL("CREATE INDEX idx_points_type ON points(type)")
        db.execSQL("CREATE INDEX idx_points_location ON points(lat,lon)")

        db.execSQL(
            """
            CREATE TABLE measurements(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                point_id INTEGER NOT NULL,
                date TEXT NOT NULL,
                potential TEXT NOT NULL,
                electrode TEXT NOT NULL DEFAULT '',
                note TEXT NOT NULL DEFAULT '',
                FOREIGN KEY(point_id) REFERENCES points(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )

        db.execSQL(
            "CREATE INDEX idx_measurements_point ON measurements(point_id,date)"
        )

        db.execSQL(
            """
            CREATE TABLE import_history(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imported_at INTEGER NOT NULL,
                total_rows INTEGER NOT NULL,
                inserted_rows INTEGER NOT NULL,
                duplicate_rows INTEGER NOT NULL,
                invalid_rows INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int
    ) {
        // حذف وابستگی قدیمی RTree؛ اطلاعات نقاط حفظ می‌شوند.
        db.execSQL("DROP TABLE IF EXISTS point_rtree")

        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_points_location ON points(lat,lon)"
        )
    }

    fun beginImport() {
        writableDatabase.beginTransaction()
    }

    fun finishImport(success: Boolean) {
        val database = writableDatabase
        if (success) {
            database.setTransactionSuccessful()
        }
        database.endTransaction()
    }

    @Synchronized
    fun addPoint(p: TpPoint): Boolean {
        val database = writableDatabase

        // تکراری فقط وقتی است که کد و هر دو مختصات یکسان باشند.
        if (p.code.isNotBlank()) {
            val cursor = database.rawQuery(
                """
                SELECT id FROM points
                WHERE code=? AND lat=? AND lon=?
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    p.code,
                    p.lat.toString(),
                    p.lon.toString()
                )
            )

            val duplicate = cursor.use { it.moveToFirst() }

            if (duplicate) return false
        }

        val values = ContentValues().apply {
            put("code", p.code)
            put("name", p.name)
            put("city", p.city)
            put("type", p.type)
            put("status", p.status)
            put("lat", p.lat)
            put("lon", p.lon)
        }

        return database.insert("points", null, values) > 0
    }

    fun count(): Long {
        return readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM points",
            null
        ).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
    }

    fun cities(): List<String> = distinct("city")

    fun types(): List<String> = distinct("type")

    fun statuses(): List<String> = distinct("status")

    fun measurementYears(): List<String> {
        return readableDatabase.rawQuery(
            """
            SELECT DISTINCT substr(date,1,4)
            FROM measurements
            WHERE date<>''
            ORDER BY 1 DESC
            """.trimIndent(),
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(0))
                }
            }
        }
    }

    private fun distinct(column: String): List<String> {
        require(
            column == "city" ||
            column == "type" ||
            column == "status"
        )

        return readableDatabase.rawQuery(
            "SELECT DISTINCT $column FROM points WHERE $column<>'' ORDER BY $column",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(0))
                }
            }
        }
    }

    fun search(
        q: String,
        city: String = "",
        type: String = "",
        status: String = "",
        year: String = "",
        limit: Int = 500
    ): List<TpPoint> {

        val sql = StringBuilder(
            """
            SELECT id,code,name,city,type,status,lat,lon
            FROM points
            WHERE 1=1
            """.trimIndent()
        )

        val args = mutableListOf<String>()

        if (q.isNotBlank()) {
            sql.append(" AND (code LIKE ? OR name LIKE ?)")
            args.add("%$q%")
            args.add("%$q%")
        }

        if (city.isNotBlank() && city != "همه شهرها") {
            sql.append(" AND city=?")
            args.add(city)
        }

        if (type.isNotBlank() && type != "همه تجهیزات") {
            sql.append(" AND type=?")
            args.add(type)
        }

        if (status.isNotBlank() && status != "همه وضعیت‌ها") {
            sql.append(" AND status=?")
            args.add(status)
        }

        if (year.isNotBlank() && year != "همه تاریخ‌ها") {
            sql.append(
                """
                AND EXISTS(
                    SELECT 1 FROM measurements m
                    WHERE m.point_id=points.id AND m.date LIKE ?
                )
                """.trimIndent()
            )
            args.add("$year%")
        }

        sql.append(" ORDER BY code LIMIT ")
        sql.append(limit.coerceIn(1, 5000))

        return readableDatabase.rawQuery(
            sql.toString(),
            args.toTypedArray()
        ).use { readPoints(it) }
    }

    // جست‌وجوی محدوده نقشه بدون استفاده از RTree
    fun inBounds(
        south: Double,
        north: Double,
        west: Double,
        east: Double,
        city: String = "",
        type: String = "",
        status: String = "",
        year: String = "",
        limit: Int = 3000
    ): List<TpPoint> {

        val sql = StringBuilder(
            """
            SELECT p.id,p.code,p.name,p.city,p.type,p.status,p.lat,p.lon
            FROM points p
            WHERE p.lat>=? AND p.lat<=?
            AND p.lon>=? AND p.lon<=?
            """.trimIndent()
        )

        val args = mutableListOf(
            south.toString(),
            north.toString(),
            west.toString(),
            east.toString()
        )

        if (city.isNotBlank() && city != "همه شهرها") {
            sql.append(" AND p.city=?")
            args.add(city)
        }

        if (type.isNotBlank() && type != "همه تجهیزات") {
            sql.append(" AND p.type=?")
            args.add(type)
        }

        if (status.isNotBlank() && status != "همه وضعیت‌ها") {
            sql.append(" AND p.status=?")
            args.add(status)
        }

        if (year.isNotBlank() && year != "همه تاریخ‌ها") {
            sql.append(
                """
                AND EXISTS(
                    SELECT 1 FROM measurements m
                    WHERE m.point_id=p.id AND m.date LIKE ?
                )
                """.trimIndent()
            )
            args.add("$year%")
        }

        sql.append(" LIMIT ")
        sql.append(limit.coerceIn(1, 5000))

        return readableDatabase.rawQuery(
            sql.toString(),
            args.toTypedArray()
        ).use { readPoints(it) }
    }

    private fun readPoints(cursor: Cursor): List<TpPoint> {
        return buildList {
            while (cursor.moveToNext()) {
                add(
                    TpPoint(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getString(5),
                        cursor.getDouble(6),
                        cursor.getDouble(7)
                    )
                )
            }
        }
    }

    fun importLogs(): List<ImportLog> {
        return readableDatabase.rawQuery(
            """
            SELECT imported_at,total_rows,inserted_rows,
                   duplicate_rows,invalid_rows
            FROM import_history
            ORDER BY id DESC
            LIMIT 30
            """.trimIndent(),
            null
        ).use { cursor ->

            buildList {
                while (cursor.moveToNext()) {
                    val time = SimpleDateFormat(
                        "yyyy/MM/dd HH:mm",
                        Locale.getDefault()
                    ).format(
                        Date(cursor.getLong(0) * 1000)
                    )

                    add(
                        ImportLog(
                            time,
                            cursor.getInt(1),
                            cursor.getInt(2),
                            cursor.getInt(3),
                            cursor.getInt(4)
                        )
                    )
                }
            }
        }
    }

    fun logImport(
        total: Int,
        inserted: Int,
        duplicates: Int,
        invalid: Int
    ) {
        val values = ContentValues().apply {
            put("imported_at", System.currentTimeMillis() / 1000)
            put("total_rows", total)
            put("inserted_rows", inserted)
            put("duplicate_rows", duplicates)
            put("invalid_rows", invalid)
        }

        writableDatabase.insert(
            "import_history",
            null,
            values
        )
    }

    fun addMeasurement(
        pointId: Long,
        date: String,
        potential: String,
        electrode: String,
        note: String
    ) {
        val values = ContentValues().apply {
            put("point_id", pointId)
            put("date", date)
            put("potential", potential)
            put("electrode", electrode)
            put("note", note)
        }

        writableDatabase.insert(
            "measurements",
            null,
            values
        )
    }

    fun measurements(pointId: Long): List<Measurement> {
        return readableDatabase.rawQuery(
            """
            SELECT date,potential,electrode,note
            FROM measurements
            WHERE point_id=?
            ORDER BY id DESC
            """.trimIndent(),
            arrayOf(pointId.toString())
        ).use { cursor ->

            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Measurement(
                            cursor.getString(0),
                            cursor.getString(1),
                            cursor.getString(2),
                            cursor.getString(3)
                        )
                    )
                }
            }
        }
    }

    fun allForExport(): Cursor {
        return readableDatabase.rawQuery(
            """
            SELECT p.code,p.name,p.city,p.type,p.status,
                   p.lat,p.lon,m.date,m.potential,m.electrode,m.note
            FROM points p
            LEFT JOIN measurements m ON p.id=m.point_id
            ORDER BY p.id,m.id
            """.trimIndent(),
            null
        )
    }
}
