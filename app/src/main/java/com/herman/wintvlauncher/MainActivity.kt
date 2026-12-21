package com.herman.wintvlauncher

import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.app.AlertDialog
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var imgWallpaper: ImageView
    private lateinit var tvTrayClock: TextView
    private lateinit var tvTrayDate: TextView
    private lateinit var tvTopDateTime: TextView
    private lateinit var imgWifiStatus: ImageView
    private lateinit var imgTopWeather: ImageView
    private lateinit var tvLocationWeather: TextView
    private lateinit var imgTaskbarWeather: ImageView
    private lateinit var tvTaskbarWeather: TextView
    private lateinit var rvFavorites: RecyclerView
    private lateinit var layoutTaskbarShortcuts: LinearLayout

    private lateinit var favAdapter: AppAdapter
    private var allInstalledApps: List<AppInfo> = emptyList()

    private val prefs by lazy { getSharedPreferences("win_launcher_prefs", Context.MODE_PRIVATE) }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            try {
                contentResolver.takePersistableUriPermission(
                    it, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }
            saveAndLoadWallpaper(it.toString())
        }
    }

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateClockAndDate()
            updateWifiStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)


        setContentView(R.layout.activity_main)
        imgTopWeather = findViewById(R.id.imgTopWeather)
        tvLocationWeather = findViewById(R.id.tvLocationWeather)
        imgTaskbarWeather = findViewById(R.id.imgTaskbarWeather)
        tvTaskbarWeather = findViewById(R.id.tvTaskbarWeather)

        fetchWeather()
        imgWallpaper = findViewById(R.id.imgWallpaper)
        tvTrayClock = findViewById(R.id.tvTrayClock)
        tvTrayDate = findViewById(R.id.tvTrayDate)
        tvTopDateTime = findViewById(R.id.tvTopDateTime)
        imgWifiStatus = findViewById(R.id.imgWifiStatus)
        rvFavorites = findViewById(R.id.rvFavorites)
        layoutTaskbarShortcuts = findViewById(R.id.layoutTaskbarShortcuts)

        val btnStart = findViewById<ImageButton>(R.id.btnStart)
        btnStart.setOnClickListener {
            showStartMenuDialog()
        }
        btnStart.setOnLongClickListener {
            showHiddenAppsDialog()
            true
        }

        findViewById<LinearLayout>(R.id.systemTray).setOnClickListener {
            showQuickSettingsDialog()
        }

        rvFavorites.layoutManager = GridLayoutManager(this, 3)
        favAdapter = AppAdapter(
            items = emptyList(),
            onClick = { launchApp(it.packageName) },
            onLongClick = { showAppOptionsDialog(it, fromStartMenu = false) }
        )
        rvFavorites.adapter = favAdapter

        loadSavedWallpaper()
        updateClockAndDate()
        updateWifiStatus()

        loadInstalledApps()
        refreshFavorites()
        rvFavorites.post { rvFavorites.getChildAt(0)?.requestFocus() }
        refreshTaskbarShortcuts()

        findViewById<ImageButton>(R.id.btnWallpaper).setOnClickListener { showWallpaperDialog() }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        findViewById<ImageButton>(R.id.btnInput).setOnClickListener {
            showInputDialog()
        }
        findViewById<ImageButton>(R.id.btnStart).setOnLongClickListener {
            showHiddenAppsDialog()
            true
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(Intent.ACTION_TIME_TICK)
        ContextCompat.registerReceiver(this, timeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        updateClockAndDate()
        updateWifiStatus()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(timeReceiver)
    }
    private fun getOrderedList(key: String): MutableList<String> {
        val raw = prefs.getString(key, "") ?: ""
        return if (raw.isBlank()) mutableListOf()
        else raw.split(",").filter { it.isNotBlank() }.toMutableList()
    }
    private fun saveOrderedList(key: String, list: List<String>) {
        prefs.edit().putString(key, list.joinToString(",")).apply()
    }
    private fun loadInstalledApps() {
        val pm = packageManager
        val appMap = linkedMapOf<String, AppInfo>()

        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        for (cat in categories) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
            val resolveInfos = pm.queryIntentActivities(intent, 0)
            for (info in resolveInfos) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName) continue
                if (!appMap.containsKey(pkg)) {
                    appMap[pkg] = AppInfo(info.loadLabel(pm).toString(), pkg, info.loadIcon(pm))
                }
            }
        }
        allInstalledApps = appMap.values.sortedBy { it.name.lowercase(Locale.getDefault()) }

        // Inisialisasi awal urutan Favorit (maks 6 aplikasi)
        if (!prefs.contains("favorites_order_initialized")) {
            val defaultFavs = allInstalledApps.take(6).map { it.packageName }
            saveOrderedList("favorite_apps_order", defaultFavs)
            prefs.edit().putBoolean("favorites_order_initialized", true).apply()
        }
    }

    private fun getFavoritePackages(): MutableList<String> = getOrderedList("favorite_apps_order")
    private fun getTaskbarPackages(): MutableList<String> = getOrderedList("taskbar_apps_order")
    private fun getHiddenPackages(): MutableSet<String> =
        prefs.getStringSet("hidden_apps", emptySet())?.toMutableSet() ?: mutableSetOf()
    private fun refreshFavorites() {
        val hidden = getHiddenPackages()
        val favOrder = getFavoritePackages().filter { !hidden.contains(it) }
        val appMap = allInstalledApps.associateBy { it.packageName }
        val favApps = favOrder.mapNotNull { appMap[it] }
        favAdapter.updateList(favApps)
    }

    private fun refreshTaskbarShortcuts() {
        layoutTaskbarShortcuts.removeAllViews()
        val hidden = getHiddenPackages()
        val taskbarOrder = getTaskbarPackages().filter { !hidden.contains(it) }
        val appMap = allInstalledApps.associateBy { it.packageName }
        val taskbarApps = taskbarOrder.mapNotNull { appMap[it] }

        val sizePx = (38 * resources.displayMetrics.density).toInt()
        val padPx = (6 * resources.displayMetrics.density).toInt()
        val marginPx = (4 * resources.displayMetrics.density).toInt()

        for (app in taskbarApps) {
            val btn = ImageButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginPx
                }
                setPadding(padPx, padPx, padPx, padPx)
                background =
                    ContextCompat.getDrawable(this@MainActivity, R.drawable.selector_app_focus)
                scaleType = ImageView.ScaleType.FIT_CENTER
                isFocusable = true
                setImageDrawable(app.icon)
                contentDescription = app.name
                setOnClickListener { launchApp(app.packageName) }
                setOnLongClickListener {
                    showAppOptionsDialog(app, fromStartMenu = false)
                    true
                }
            }
            layoutTaskbarShortcuts.addView(btn)
        }
    }

    private fun showStartMenuDialog() {
        val dialog = Dialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_start_menu, null)
        dialog.setContentView(view)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            val params = attributes
            params.y = (62 * resources.displayMetrics.density).toInt() // Mengambang di atas taskbar
            params.width = (560 * resources.displayMetrics.density).toInt()
            params.height = (440 * resources.displayMetrics.density).toInt()
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            attributes = params
        }

        val etSearch = view.findViewById<EditText>(R.id.etSearchApp)
        val rvAllApps = view.findViewById<RecyclerView>(R.id.rvAllApps)
        rvAllApps.layoutManager = GridLayoutManager(this, 5)

        val hidden = getHiddenPackages()
        val visibleApps = allInstalledApps.filter { !hidden.contains(it.packageName) }

        val allAdapter = AppAdapter(
            items = visibleApps,
            onClick = {
                dialog.dismiss()
                launchApp(it.packageName)
            },
            onLongClick = { showAppOptionsDialog(it, fromStartMenu = true) }
        )
        rvAllApps.adapter = allAdapter
        rvAllApps.post { rvAllApps.requestFocus() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim().lowercase(Locale.getDefault())
                val filtered = if (query.isEmpty()) visibleApps
                else visibleApps.filter { it.name.lowercase(Locale.getDefault()).contains(query) }
                allAdapter.updateList(filtered)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        dialog.show()
    }

    private fun showAppOptionsDialog(app: AppInfo, fromStartMenu: Boolean) {
        val favs = getFavoritePackages()
        val taskbar = getTaskbarPackages()
        val hidden = getHiddenPackages()

        val favIndex = favs.indexOf(app.packageName)
        val taskbarIndex = taskbar.indexOf(app.packageName)
        val isFav = favIndex != -1
        val isTaskbar = taskbarIndex != -1

        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        options.add("Buka Aplikasi")
        actions.add { launchApp(app.packageName) }

        // Opsi geser urutan Favorit
        if (isFav && !fromStartMenu) {
            if (favIndex > 0) {
                options.add("Geser Kiri (Favorit)")
                actions.add {
                    java.util.Collections.swap(favs, favIndex, favIndex - 1)
                    saveOrderedList("favorite_apps_order", favs)
                    refreshFavorites()
                }
            }
            if (favIndex < favs.size - 1) {
                options.add("Geser Kanan (Favorit)")
                actions.add {
                    java.util.Collections.swap(favs, favIndex, favIndex + 1)
                    saveOrderedList("favorite_apps_order", favs)
                    refreshFavorites()
                }
            }
        }

        // Opsi geser urutan Taskbar
        if (isTaskbar && !fromStartMenu) {
            if (taskbarIndex > 0) {
                options.add("Geser Kiri (Taskbar)")
                actions.add {
                    java.util.Collections.swap(taskbar, taskbarIndex, taskbarIndex - 1)
                    saveOrderedList("taskbar_apps_order", taskbar)
                    refreshTaskbarShortcuts()
                }
            }
            if (taskbarIndex < taskbar.size - 1) {
                options.add("Geser Kanan (Taskbar)")
                actions.add {
                    java.util.Collections.swap(taskbar, taskbarIndex, taskbarIndex + 1)
                    saveOrderedList("taskbar_apps_order", taskbar)
                    refreshTaskbarShortcuts()
                }
            }
        }

        // Pin / Hapus Favorit
        options.add(if (isFav) "Hapus dari Favorit (Kiri)" else "Pin ke Favorit (Kiri)")
        actions.add {
            if (isFav) favs.remove(app.packageName) else favs.add(app.packageName)
            saveOrderedList("favorite_apps_order", favs)
            refreshFavorites()
        }

        // Pin / Lepas Taskbar
        options.add(if (isTaskbar) "Lepas dari Taskbar" else "Pin ke Taskbar")
        actions.add {
            if (isTaskbar) taskbar.remove(app.packageName) else taskbar.add(app.packageName)
            saveOrderedList("taskbar_apps_order", taskbar)
            refreshTaskbarShortcuts()
        }

        // Sembunyikan Aplikasi
        options.add("Sembunyikan Aplikasi")
        actions.add {
            hidden.add(app.packageName)
            prefs.edit().putStringSet("hidden_apps", hidden).apply()
            refreshFavorites()
            refreshTaskbarShortcuts()
            Toast.makeText(this, "${app.name} disembunyikan", Toast.LENGTH_SHORT).show()
        }

        // Info Aplikasi
        options.add("Info Aplikasi")
        actions.add {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", app.packageName, null)
            }
            startActivity(intent)
        }

        AlertDialog.Builder(this)
            .setTitle(app.name)
            .setItems(options.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    private fun launchApp(pkg: String) {
        val launchIntent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            Toast.makeText(this, "Tidak bisa membuka aplikasi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateClockAndDate() {
        val now = Date()
        tvTrayClock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        tvTrayDate.text = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(now)
        tvTopDateTime.text = SimpleDateFormat("EEEE, dd MMM yyyy  HH:mm", Locale("id", "ID")).format(now)
    }

    private fun updateWifiStatus() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = cm.getNetworkCapabilities(cm.activeNetwork)
        val connected = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        val color = if (connected) android.R.color.white else android.R.color.holo_red_light
        imgWifiStatus.setColorFilter(ContextCompat.getColor(this, color))
    }

    private fun showWallpaperDialog() {
        val options = arrayOf("Pilih Gambar dari Lokal / USB", "Masukkan URL Gambar", "Reset ke Default")
        AlertDialog.Builder(this)
            .setTitle("Ganti Wallpaper")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickImageLauncher.launch(arrayOf("image/*"))
                    1 -> showUrlInputDialog()
                    2 -> {
                        prefs.edit().remove("wallpaper_source").apply()
                        imgWallpaper.setImageResource(R.drawable.wallxp)
                    }

                }
            }
            .show()
    }

    private fun showUrlInputDialog() {
        val input = EditText(this).apply { hint = "https://contoh.com/gambar.jpg" }
        AlertDialog.Builder(this)
            .setTitle("URL Wallpaper")
            .setView(input)
            .setPositiveButton("Pasang") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) saveAndLoadWallpaper(url)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun saveAndLoadWallpaper(source: String) {
        prefs.edit().putString("wallpaper_source", source).apply()
        loadSavedWallpaper()
    }

    private fun loadSavedWallpaper() {
        val source = prefs.getString("wallpaper_source", null)
        if (!source.isNullOrEmpty()) {
            Glide.with(this)
                .load(source)
                .error(R.drawable.wallxp)
                .centerCrop()
                .into(imgWallpaper)
        } else {
            imgWallpaper.setImageResource(R.drawable.wallxp)
        }
    }
    private fun fetchWeather() {
        Thread {
            var lat = -6.1189
            var lon = 106.9061
            var city = "Jakarta Utara"

            // 1. Coba deteksi lokasi dari IP (kalau gagal, pakai cadangan di atas)
            try {
                val locUrl = URL("https://ipwho.is/")
                val locConn = locUrl.openConnection() as HttpURLConnection
                locConn.connectTimeout = 5000
                locConn.readTimeout = 5000
                val locResponse = locConn.inputStream.bufferedReader().use { it.readText() }
                locConn.disconnect()

                val locJson = JSONObject(locResponse)
                if (locJson.optBoolean("success", false)) {
                    lat = locJson.optDouble("latitude", lat)
                    lon = locJson.optDouble("longitude", lon)
                    city = locJson.optString("city", city)
                }
            } catch (_: Exception) {
                // Tetap lanjut pakai koordinat cadangan
            }

            // 2. Ambil cuaca dari Open-Meteo
            try {
                val weatherUrl = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                )
                val conn = weatherUrl.openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val current = JSONObject(response).getJSONObject("current_weather")
                val temp = current.getDouble("temperature").toInt()
                val code = current.getInt("weathercode")

                val (desc, iconRes) = when (code) {
                    0 -> "Cerah" to R.drawable.ic_weather_sunny
                    1, 2, 3, 45, 48 -> "Berawan" to R.drawable.ic_weather_cloudy
                    in 51..67, in 80..82 -> "Hujan" to R.drawable.ic_weather_rain
                    in 95..99 -> "Badai Petir" to R.drawable.ic_weather_storm
                    else -> "Berawan" to R.drawable.ic_weather_cloudy
                }

                runOnUiThread {
                    tvLocationWeather.text = "$city • ${temp}°C $desc"
                    tvTaskbarWeather.text = "${temp}°C\n$desc"
                    imgTopWeather.setImageResource(iconRes)
                    imgTaskbarWeather.setImageResource(iconRes)
                }
            } catch (e: Exception) {
                android.util.Log.e("WinTVWeather", "Gagal memuat cuaca", e)
                runOnUiThread {
                    tvLocationWeather.text = "Cuaca • Offline"
                    tvTaskbarWeather.text = "--°C\nOffline"
                }
            }
        }.start()
    }
    private fun showInputDialog() {
        val tvInputManager = getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        val inputList = mutableListOf<Pair<String, TvInputInfo>>()

        tvInputManager?.tvInputList?.forEach { info ->
            // Ambil input eksternal (HDMI, AV, Komponen) & Tuner TV
            val isPhysical = info.type == TvInputInfo.TYPE_TUNER ||
                    info.type == TvInputInfo.TYPE_HDMI ||
                    info.type == TvInputInfo.TYPE_COMPOSITE ||
                    info.type == TvInputInfo.TYPE_COMPONENT

            if (isPhysical) {
                val label = info.loadCustomLabel(this)?.toString()
                    ?: info.loadLabel(this).toString()
                if (!label.contains("Google Play", ignoreCase = true)) {
                    inputList.add(label to info)
                }
            }
        }

        if (inputList.isEmpty()) {
            // Cadangan jika di emulator (tidak punya port HDMI fisik) atau TV tidak mengekspos list
            try {
                startActivity(Intent("com.android.tv.action.VIEW_INPUTS"))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                    Toast.makeText(this, "Daftar HDMI tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    Toast.makeText(this, "Tidak bisa membuka menu Input", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val labels = inputList.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih Input / HDMI")
            .setItems(labels) { _, which ->
                val selectedInfo = inputList[which].second
                openTvInput(selectedInfo)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openTvInput(info: TvInputInfo) {
        try {
            val uri = if (info.type == TvInputInfo.TYPE_TUNER) {
                TvContract.buildChannelsUriForInput(info.id)
            } else {
                TvContract.buildChannelUriForPassthroughInput(info.id)
            }
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                if (info.type == TvInputInfo.TYPE_TUNER) {
                    val tclTvPackage = "com.tcl.tv"
                    if (packageManager.getLaunchIntentForPackage(tclTvPackage) != null) {
                        setPackage(tclTvPackage)
                    }
                }
            }
            startActivity(intent)
        } catch (e: Exception) {
            packageManager.getLaunchIntentForPackage("com.tcl.tv")?.let {
                startActivity(it)
            }
        }
    }
    private fun showQuickSettingsDialog() {
        val dialog = Dialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_quick_settings, null)
        dialog.setContentView(view)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.END)
            val params = attributes
            params.x = (16 * resources.displayMetrics.density).toInt()
            params.y = (62 * resources.displayMetrics.density).toInt()
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            attributes = params
        }

        view.findViewById<LinearLayout>(R.id.btnQuickWifi).setOnClickListener {
            dialog.dismiss()
            openSystemSetting(Settings.ACTION_WIFI_SETTINGS)
        }
        view.findViewById<LinearLayout>(R.id.btnQuickBluetooth).setOnClickListener {
            dialog.dismiss()
            openSystemSetting(Settings.ACTION_BLUETOOTH_SETTINGS)
        }
        view.findViewById<LinearLayout>(R.id.btnQuickSound).setOnClickListener {
            dialog.dismiss()
            openSystemSetting(Settings.ACTION_SOUND_SETTINGS)
        }
        view.findViewById<LinearLayout>(R.id.btnQuickInput).setOnClickListener {
            dialog.dismiss()
            showInputDialog()
        }

        dialog.show()
    }

    private fun openSystemSetting(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Menu tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun showHiddenAppsDialog() {
        val hidden = getHiddenPackages()
        if (hidden.isEmpty()) {
            Toast.makeText(this, "Tidak ada aplikasi yang disembunyikan", Toast.LENGTH_SHORT).show()
            return
        }
        val hiddenApps = allInstalledApps.filter { hidden.contains(it.packageName) }
        val names = hiddenApps.map { it.name }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Pulihkan Aplikasi Tersembunyi")
            .setItems(names) { _, which ->
                val app = hiddenApps[which]
                hidden.remove(app.packageName)
                prefs.edit().putStringSet("hidden_apps", hidden).apply()
                refreshFavorites()
                refreshTaskbarShortcuts()
                Toast.makeText(this, "${app.name} ditampilkan kembali", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }
}