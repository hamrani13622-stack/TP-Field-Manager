package ir.tp.navigator

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import android.net.Uri
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.setPadding
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var db: TpDb
    private lateinit var map: MapView
    private lateinit var countLabel: TextView
    private lateinit var search: EditText
    private lateinit var citySpinner: Spinner
    private lateinit var typeSpinner: Spinner
    private lateinit var statusSpinner: Spinner
    private lateinit var yearSpinner: Spinner
    private lateinit var list: LinearLayout
    private lateinit var mapOverlay: TpCircleOverlay

    private val worker = Executors.newSingleThreadExecutor()

    private var selectedCity = "همه شهرها"
    private var selectedType = "همه تجهیزات"
    private var selectedStatus = "همه وضعیت‌ها"
    private var selectedYear = "همه تاریخ‌ها"

    private val importPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { importFile(it) }
        }

    private val exportPicker =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
        ) { uri ->
            uri?.let { exportFile(it) }
        }

    private val backupPicker =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            uri?.let { backupDatabase(it) }
        }

    private val restorePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { restoreDatabase(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            Configuration.getInstance().userAgentValue = packageName
            db = TpDb(this)

            buildUi()
            refreshFilters()

            // پس از آماده‌شدن اندازه نقشه، اطلاعات بارگذاری می‌شوند.
            map.post {
                if (!isFinishing && !isDestroyed) {
                    try {
                        refreshAll()
                    } catch (e: Exception) {
                        showError("خطا در بارگذاری اطلاعات", e)
                    }
                }
            }

        } catch (e: Throwable) {
            showError("خطا در شروع برنامه", e)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(248, 249, 251))
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8)
        }

        toolbar.addView(
            TextView(this).apply {
                text = "TP Navigator"
                textSize = 20f
                setTextColor(Color.BLACK)
                setPadding(8)
            },
            LinearLayout.LayoutParams(0, 48, 1f)
        )

        toolbar.addView(button("ورود Excel") {
            importPicker.launch(
                arrayOf(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/octet-stream",
                    "*/*"
                )
            )
        })

        toolbar.addView(button("خروجی Excel") {
            exportPicker.launch("TP_Navigator.xlsx")
        })

        root.addView(toolbar)

        val backupBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        backupBar.addView(
            button("پشتیبان‌گیری") {
                backupPicker.launch("TP_Navigator_Backup.db")
            },
            LinearLayout.LayoutParams(0, 44, 1f)
        )

        backupBar.addView(
            button("بازیابی پشتیبان") {
                restorePicker.launch(
                    arrayOf(
                        "application/octet-stream",
                        "application/x-sqlite3",
                        "*/*"
                    )
                )
            },
            LinearLayout.LayoutParams(0, 44, 1f)
        )

        backupBar.addView(
            button("سوابق ورود") {
                showImportHistory()
            },
            LinearLayout.LayoutParams(0, 44, 1f)
        )

        root.addView(backupBar)

        search = EditText(this).apply {
            hint = "جست‌وجوی کد یا نام تجهیز"
            setSingleLine(true)
            setPadding(12)
        }

        root.addView(search, LinearLayout.LayoutParams(-1, 48))

        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        citySpinner = Spinner(this)
        typeSpinner = Spinner(this)

        filters.addView(
            citySpinner,
            LinearLayout.LayoutParams(0, 48, 1f)
        )

        filters.addView(
            typeSpinner,
            LinearLayout.LayoutParams(0, 48, 1f)
        )

        root.addView(filters)

        val filters2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        statusSpinner = Spinner(this)
        yearSpinner = Spinner(this)

        filters2.addView(
            statusSpinner,
            LinearLayout.LayoutParams(0, 48, 1f)
        )

        filters2.addView(
            yearSpinner,
            LinearLayout.LayoutParams(0, 48, 1f)
        )

        root.addView(filters2)

        countLabel = TextView(this).apply {
            text = "تعداد رکوردها: ۰"
            textSize = 13f
            setTextColor(Color.DKGRAY)
            setPadding(8)
        }

        root.addView(countLabel)

        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(13.5)
            controller.setCenter(GeoPoint(30.425, 48.19))
            setUseDataConnection(true)
        }

        mapOverlay = TpCircleOverlay()
        map.overlays.add(mapOverlay)

        root.addView(
            map,
            LinearLayout.LayoutParams(-1, 0, 1.2f)
        )

        val listTitle = TextView(this).apply {
            text = "فهرست نقاط (برای ثبت اندازه‌گیری روی نقطه بزنید)"
            textSize = 14f
            setTextColor(Color.BLACK)
            setPadding(10)
        }

        root.addView(listTitle)

        val scroll = ScrollView(this)

        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        scroll.addView(list)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(-1, 0, 0.8f)
        )

        setContentView(root)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) {}

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) {
                refreshList()
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        citySpinner.onItemSelectedListener = spinnerListener {
            selectedCity = it
            refreshAll()
        }

        typeSpinner.onItemSelectedListener = spinnerListener {
            selectedType = it
            refreshAll()
        }

        statusSpinner.onItemSelectedListener = spinnerListener {
            selectedStatus = it
            refreshAll()
        }

        yearSpinner.onItemSelectedListener = spinnerListener {
            selectedYear = it
            refreshAll()
        }

        map.addMapListener(object : org.osmdroid.events.MapListener {
            override fun onScroll(
                event: org.osmdroid.events.ScrollEvent?
            ): Boolean {
                refreshMap()
                return true
            }

            override fun onZoom(
                event: org.osmdroid.events.ZoomEvent?
            ): Boolean {
                refreshMap()
                return true
            }
        })
    }

    private fun spinnerListener(
        onSelect: (String) -> Unit
    ) = object : AdapterView.OnItemSelectedListener {

        override fun onNothingSelected(parent: AdapterView<*>?) {}

        override fun onItemSelected(
            parent: AdapterView<*>?,
            view: View?,
            position: Int,
            id: Long
        ) {
            (parent?.getItemAtPosition(position) as? String)?.let(onSelect)
        }
    }

    private fun button(
        label: String,
        action: () -> Unit
    ) = Button(this).apply {
        text = label
        textSize = 12f
        setOnClickListener { action() }
    }

    private fun refreshFilters() {
        val cities = listOf("همه شهرها") + db.cities()
        val types = listOf("همه تجهیزات") + db.types()
        val statuses = listOf("همه وضعیت‌ها") + db.statuses()
        val years = listOf("همه تاریخ‌ها") + db.measurementYears()

        citySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            cities
        )

        typeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            types
        )

        statusSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            statuses
        )

        yearSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            years
        )

        citySpinner.setSelection(0)
        typeSpinner.setSelection(0)
        statusSpinner.setSelection(0)
        yearSpinner.setSelection(0)
    }

    private fun refreshAll() {
        if (!::db.isInitialized || !::countLabel.isInitialized) return

        try {
            countLabel.text = "تعداد رکوردها: ${db.count()}"
            refreshList()
            refreshMap()
        } catch (e: Exception) {
            showError("خطا در تازه‌سازی اطلاعات", e)
        }
    }

    private fun refreshList() {
        if (!::db.isInitialized || !::list.isInitialized) return

        val query = search.text?.toString().orEmpty()
        val city = selectedCity
        val type = selectedType
        val status = selectedStatus
        val year = selectedYear

        worker.execute {
            try {
                val points = db.search(
                    query,
                    city,
                    type,
                    status,
                    year,
                    120
                )

                runOnUiThread {
                    if (isFinishing || isDestroyed || !::list.isInitialized) {
                        return@runOnUiThread
                    }

                    list.removeAllViews()

                    points.forEach { p ->
                        val row = TextView(this).apply {
                            text =
                                "${p.code.ifBlank { "بدون کد" }} | ${p.name} | ${p.city}\n" +
                                "${p.lat}, ${p.lon}"

                            textSize = 13f
                            setTextColor(Color.DKGRAY)
                            setPadding(12)
                            setBackgroundColor(Color.WHITE)

                            setOnClickListener {
                                showMeasurements(p)
                            }
                        }

                        list.addView(
                            row,
                            LinearLayout.LayoutParams(-1, -2).apply {
                                bottomMargin = 2
                            }
                        )
                    }

                    if (points.isEmpty()) {
                        list.addView(
                            TextView(this).apply {
                                text = "رکوردی یافت نشد"
                                setPadding(12)
                            }
                        )
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this,
                            "خطا در جست‌وجو: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun refreshMap() {
        if (!::map.isInitialized || !::mapOverlay.isInitialized) return
        if (map.width == 0 || map.height == 0) return

        try {
            val box = map.boundingBox
            val city = selectedCity
            val type = selectedType
            val status = selectedStatus
            val year = selectedYear

            worker.execute {
                try {
                    val points = db.inBounds(
                        box.latSouth,
                        box.latNorth,
                        box.lonWest,
                        box.lonEast,
                        city,
                        type,
                        status,
                        year,
                        2500
                    )

                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            mapOverlay.points = points
                            map.invalidate()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this,
                                "خطای بارگذاری نقشه: ${e.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            showError("خطا در نمایش نقشه", e)
        }
    }

    private fun importFile(uri: Uri) {
        Toast.makeText(
            this,
            "ورود فایل آغاز شد؛ لطفاً برنامه را نبندید.",
            Toast.LENGTH_LONG
        ).show()

        worker.execute {
            try {
                val result = XlsxCodec.import(
                    uri,
                    contentResolver,
                    db
                )

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread

                    refreshFilters()
                    refreshAll()

                    AlertDialog.Builder(this)
                        .setTitle("پایان ورود اطلاعات")
                        .setMessage(
                            "کل ردیف‌ها: ${result.total}\n" +
                            "ثبت‌شده: ${result.inserted}\n" +
                            "تکراری دقیق: ${result.duplicates}\n" +
                            "مختصات نامعتبر: ${result.invalid}"
                        )
                        .setPositiveButton("باشه", null)
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showError("خطا در ورود اکسل", e)
                    }
                }
            }
        }
    }

    private fun exportFile(uri: Uri) {
        worker.execute {
            try {
                XlsxCodec.export(
                    uri,
                    contentResolver,
                    db
                )

                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this,
                            "فایل Excel ذخیره شد.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showError("خطا در خروجی اکسل", e)
                    }
                }
            }
        }
    }

    private fun showImportHistory() {
        try {
            val logs = db.importLogs()

            val message = if (logs.isEmpty()) {
                "هنوز فایلی وارد نشده است."
            } else {
                logs.joinToString("\n\n") {
                    "${it.time}\n" +
                    "کل: ${it.total} | ثبت: ${it.inserted} | " +
                    "تکراری: ${it.duplicates} | نامعتبر: ${it.invalid}"
                }
            }

            AlertDialog.Builder(this)
                .setTitle("سوابق ورود فایل Excel")
                .setMessage(message)
                .setPositiveButton("بستن", null)
                .show()
        } catch (e: Exception) {
            showError("خطا در خواندن سوابق", e)
        }
    }

    private fun backupDatabase(uri: Uri) {
        worker.execute {
            try {
                db.close()

                val source = getDatabasePath("tp_navigator.db")

                contentResolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("فایل مقصد باز نشد")

                db = TpDb(this)

                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this,
                            "پشتیبان ذخیره شد.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: Exception) {
                try {
                    db = TpDb(this)
                } catch (_: Exception) {}

                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showError("خطا در پشتیبان‌گیری", e)
                    }
                }
            }
        }
    }

    private fun restoreDatabase(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("بازیابی اطلاعات")
            .setMessage(
                "اطلاعات فعلی برنامه با نسخه پشتیبان جایگزین می‌شود. ادامه می‌دهید؟"
            )
            .setNegativeButton("انصراف", null)
            .setPositiveButton("بازیابی") { _, _ ->

                worker.execute {
                    try {
                        val temp = File(cacheDir, "restore_tp.db")

                        contentResolver.openInputStream(uri)?.use { input ->
                            temp.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        } ?: throw IllegalStateException(
                            "فایل انتخاب‌شده خوانده نشد"
                        )

                        val check = SQLiteDatabase.openDatabase(
                            temp.absolutePath,
                            null,
                            SQLiteDatabase.OPEN_READONLY
                        )

                        try {
                            check.rawQuery(
                                "SELECT COUNT(*) FROM points",
                                null
                            ).use {
                                if (!it.moveToFirst()) {
                                    throw IllegalStateException(
                                        "فایل پشتیبان معتبر نیست"
                                    )
                                }
                            }
                        } finally {
                            check.close()
                        }

                        db.close()

                        val target = getDatabasePath("tp_navigator.db")
                        temp.copyTo(target, true)
                        temp.delete()

                        db = TpDb(this)

                        // اطمینان از بازشدن دیتابیس بازیابی‌شده
                        db.count()

                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                refreshFilters()
                                refreshAll()

                                Toast.makeText(
                                    this,
                                    "بازیابی انجام شد.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    } catch (e: Exception) {
                        try {
                            db = TpDb(this)
                        } catch (_: Exception) {}

                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                showError("بازیابی ناموفق بود", e)
                            }
                        }
                    }
                }
            }
            .show()
    }

    private fun showMeasurements(p: TpPoint) {
        try {
            val fields = listOf(
                EditText(this).apply {
                    hint = "تاریخ اندازه‌گیری (مثلاً 1405/09/26)"
                    setSingleLine(true)
                },
                EditText(this).apply {
                    hint = "پتانسیل (mV)"
                    setSingleLine(true)
                },
                EditText(this).apply {
                    hint = "نوع الکترود مرجع (مثلاً Cu/CuSO4)"
                    setSingleLine(true)
                },
                EditText(this).apply {
                    hint = "توضیحات"
                }
            )

            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(18)
            }

            fields.forEach {
                layout.addView(
                    it,
                    LinearLayout.LayoutParams(-1, 48)
                )
            }

            val history = db.measurements(p.id)
                .take(5)
                .joinToString("\n") {
                    "${it.date}: ${it.potential} mV (${it.electrode})"
                }

            AlertDialog.Builder(this)
                .setTitle("اندازه‌گیری حفاظت کاتدی\n${p.code} ${p.name}")
                .setMessage(
                    if (history.isBlank()) {
                        "سابقه‌ای ثبت نشده است."
                    } else {
                        "آخرین اندازه‌گیری‌ها:\n$history"
                    }
                )
                .setView(layout)
                .setNegativeButton("بستن", null)
                .setPositiveButton("ثبت اندازه‌گیری") { _, _ ->

                    if (
                        fields[0].text.isNotBlank() &&
                        fields[1].text.isNotBlank()
                    ) {
                        try {
                            db.addMeasurement(
                                p.id,
                                fields[0].text.toString(),
                                fields[1].text.toString(),
                                fields[2].text.toString(),
                                fields[3].text.toString()
                            )

                            Toast.makeText(
                                this,
                                "اندازه‌گیری ثبت شد.",
                                Toast.LENGTH_SHORT
                            ).show()

                            refreshFilters()
                        } catch (e: Exception) {
                            showError("خطا در ثبت اندازه‌گیری", e)
                        }
                    } else {
                        Toast.makeText(
                            this,
                            "تاریخ و پتانسیل الزامی است.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .show()
        } catch (e: Exception) {
            showError("خطا در نمایش اندازه‌گیری", e)
        }
    }

    private fun showError(title: String, e: Throwable) {
        val message = "${e.message ?: e.javaClass.simpleName}\n\n" +
                e.stackTraceToString()

        if (isFinishing || isDestroyed) return

        val errorText = TextView(this).apply {
            text = message
            textSize = 12f
            setTextColor(Color.RED)
            setPadding(16)
        }

        val scroll = ScrollView(this).apply {
            addView(errorText)
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("بستن", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (::map.isInitialized) {
            map.onResume()
        }
    }

    override fun onPause() {
        if (::map.isInitialized) {
            map.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdown()

        if (::db.isInitialized) {
            db.close()
        }

        super.onDestroy()
    }

    private inner class TpCircleOverlay : Overlay() {

        var points: List<TpPoint> = emptyList()

        private val paints = HashMap<String, Paint>()

        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        private fun paintFor(type: String): Paint =
            paints.getOrPut(type) {
                val hue = (
                    (type.hashCode().toLong() and 0x7fffffffL) % 360
                ).toFloat()

                val color = Color.HSVToColor(
                    floatArrayOf(hue, 0.78f, 0.82f)
                )

                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    style = Paint.Style.FILL
                }
            }

        override fun draw(
            canvas: Canvas,
            mapView: MapView,
            shadow: Boolean
        ) {
            if (shadow) return

            val projection = mapView.projection

            points.forEach { p ->
                val px = projection.toPixels(
                    GeoPoint(p.lat, p.lon),
                    null
                )

                canvas.drawCircle(
                    px.x.toFloat(),
                    px.y.toFloat(),
                    5f,
                    paintFor(p.type)
                )

                canvas.drawCircle(
                    px.x.toFloat(),
                    px.y.toFloat(),
                    5f,
                    edge
                )
            }
        }
    }
}
