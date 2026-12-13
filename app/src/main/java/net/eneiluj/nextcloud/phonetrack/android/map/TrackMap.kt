package net.eneiluj.nextcloud.phonetrack.android.map

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import net.eneiluj.nextcloud.phonetrack.model.LatLon
import net.eneiluj.nextcloud.phonetrack.model.Outlines
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.util.MapUtils
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import net.eneiluj.nextcloud.phonetrack.util.ThemeUtils
import org.mapsforge.map.android.rendertheme.AssetsRenderTheme
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The map layers to choose from, by the names saved in the settings. */
object MapLayers {
    const val MAPSFORGE = "MapsForge"
    const val OPEN_CYCLE_MAP = "OpenCycleMap"

    /** Thunderforest's key, entered on this phone: OpenCycleMap is only offered with one. */
    const val PREF_THUNDERFOREST_KEY = "map_thunderforest_key"

    private const val THUNDERFOREST_SOURCE = "ThunderforestCycle"

    private val cyclOsm = XYTileSource(
        "CyclOSM", 0, 20, 256, ".png",
        arrayOf(
            "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://c.tile-cyclosm.openstreetmap.fr/cyclosm/",
        ),
        "© OpenStreetMap contributors, CyclOSM",
    )

    // (Hike bike map was dropped: its server, tiles.wmflabs.org, is gone.)
    private fun online(context: Context): Map<String, ITileSource> {
        val key = thunderforestKey(context)
        return linkedMapOf<String, ITileSource>(
            MapOptions.DEFAULT_LAYER to TileSourceFactory.MAPNIK,
            "OpenTopoMap" to TileSourceFactory.OpenTopo,
            "CyclOSM" to cyclOsm,
        ).apply {
            if (key != null) {
                // a new cache name: tiles fetched without a key carry a watermark
                put(OPEN_CYCLE_MAP, XYTileSource(
                    THUNDERFOREST_SOURCE, 1, 22, 256, ".png?apikey=$key",
                    arrayOf(
                        "https://a.tile.thunderforest.com/cycle/",
                        "https://b.tile.thunderforest.com/cycle/",
                        "https://c.tile.thunderforest.com/cycle/",
                    ),
                    "Maps © Thunderforest, Data © OpenStreetMap contributors",
                ))
            }
            put("ESRI Aerial", esri("ARCGisOnline", "World_Imagery"))
            put("ESRI Topo with relief", esri("ARCGisOnlineTopo", "World_Topo_Map"))
        }
    }

    fun thunderforestKey(context: Context): String? =
        PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_THUNDERFOREST_KEY, null)
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun esri(name: String, service: String) = object : OnlineTileSourceBase(
        name, 1, 19, 256, "",
        arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/$service/MapServer/tile/"),
        "Esri ArcgisOnline",
    ) {
        override fun getTileURLString(tileIndex: Long) =
            baseUrl + MapTileIndex.getZoom(tileIndex) + "/" + MapTileIndex.getY(tileIndex) + "/" + MapTileIndex.getX(tileIndex)
    }

    /** The online layers, then offline maps when map files were imported. */
    fun names(context: Context): List<String> =
        online(context).keys.toList() + listOfNotNull(MAPSFORGE.takeIf { MapUtils.findMapFiles(context).isNotEmpty() })

    fun online(context: Context, name: String): ITileSource? = online(context)[name]

    /** The layer whose images osmdroid stores under [source]. */
    fun ofSource(context: Context, source: String): String =
        if (source == THUNDERFOREST_SOURCE) OPEN_CYCLE_MAP
        else online(context).entries.firstOrNull { it.value.name() == source }?.key ?: source
}

/**
 * The osmdroid map: one marker and line per device, my position, rotation and the layers.
 * Owned by the activity (it's a view), fed from [MapState].
 */
class TrackMap(private val context: Context, camera: Camera?) {

    val view: MapView
    private val myLocation: MyLocationNewOverlay
    private val rotation: RotationGestureOverlay
    private val lines = HashMap<String, Polyline>()
    /** The points each line was last given. */
    private val drawn = HashMap<String, List<BasicLocation>>()
    private val markers = HashMap<String, Marker>()
    private val pins = HashMap<String, PinDrawable>()
    private val appColor = ThemeUtils.primaryColor(context)
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd\nHH:mm:ss z", Locale.ROOT)
    private var layer: String? = null
    private var options: MapOptions? = null

    init {
        // must come before the view: sets the tile cache and the user agent
        MapImages.configure(context)
        view = MapView(context).apply {
            setMaxZoomLevel(20.0)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.ALWAYS)
        }
        myLocation = MyLocationNewOverlay(GpsMyLocationProvider(context), view).apply {
            setDirectionArrow(icon(R.mipmap.ic_my_position), icon(R.mipmap.ic_my_direction))
        }
        rotation = RotationGestureOverlay(view)
        val metrics = context.resources.displayMetrics
        val scaleBar = ScaleBarOverlay(view).apply {
            setCentred(true)
            setScaleBarOffset(metrics.widthPixels / 2, 10)
        }
        val copyright = CopyrightOverlay(context).apply { setTextColor(Color.BLACK) }
        view.overlays.addAll(listOf(myLocation, rotation, copyright, scaleBar))
        if (camera != null) {
            view.controller.setZoom(camera.zoom)
            view.controller.setCenter(GeoPoint(camera.latitude, camera.longitude))
            view.mapOrientation = camera.orientation
        } else {
            view.controller.setZoom(2.0)
        }
    }

    fun camera(): Camera = view.mapCenter.let { Camera(it.latitude, it.longitude, view.zoomLevelDouble, view.mapOrientation) }

    fun onResume() {
        view.onResume()
        // onResume always turns my position on
        options?.let { applyMyPosition(it) }
    }

    fun onPause() = view.onPause()

    fun onDestroy() = view.onDetach()

    /** Draws the devices on the map: newest on top, the selected one above all. */
    fun show(devices: List<DeviceView>, selected: String?) {
        val names = devices.map { it.name }.toSet()
        (lines.keys - names).forEach { lines.remove(it)?.let(view.overlays::remove); drawn.remove(it) }
        (markers.keys - names).forEach { markers.remove(it)?.let(view.overlays::remove); pins.remove(it) }

        for (device in devices) {
            val color = colorOf(device.color)
            val line = lines.getOrPut(device.name) { Polyline() }
            line.outlinePaint.color = color
            // not when only a button was pressed, say: a line can be long
            if (drawn[device.name] !== device.line) {
                line.setPoints(device.line.map { GeoPoint(it.lat, it.lon) })
                drawn[device.name] = device.line
            }

            val marker = markers.getOrPut(device.name) { Marker(view) }
            val pin = pins[device.name]
            if (pin == null || pin.tint != color || pin.accuracy != device.last.accuracy) {
                pins[device.name] = PinDrawable(device.name.take(1), color, device.last.accuracy).also { marker.icon = it }
            }
            marker.position = GeoPoint(device.last.lat, device.last.lon)
            marker.title = describe(device.name, device.last)
        }

        // order: older devices under newer ones, the selected one on top
        val ordered = devices.sortedWith(compareBy<DeviceView> { it.name == selected }.thenBy { it.last.timestamp })
        view.overlays.removeAll(lines.values.toSet() + markers.values.toSet())
        for (device in ordered.filter { it.onMap }) {
            view.overlays.add(lines.getValue(device.name))
            view.overlays.add(markers.getValue(device.name))
        }
        view.invalidate()
    }

    /** Zooms to the newest point of each device on the map, or only the selected one. */
    fun zoomTo(devices: List<DeviceView>, selected: String?) {
        val points = devices
            .filter { if (selected == null) it.onMap else it.name == selected }
            // the whole line when it's drawn, else just where the device was last
            .flatMap { device -> if (device.shown) device.line + device.last else listOf(device.last) }
            .distinctBy { it.lat to it.lon }
            .map { GeoPoint(it.lat, it.lon) }
        // past the map source's own zoom levels there are no images to fetch: the map stays empty
        val most = minOf(AUTO_ZOOM, view.tileProvider.tileSource.maximumZoomLevel.toDouble())
        when {
            points.isEmpty() -> Unit
            points.size == 1 -> {
                if (view.zoomLevelDouble > most) view.controller.animateTo(points[0])
                else view.controller.animateTo(points[0], most, 1000L)
            }
            // before the first layout the view has no size to fit the box into
            view.width == 0 -> view.post { zoomTo(devices, selected) }
            else -> view.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), true, 120, most, null)
        }
    }

    /** Loads the current layer again, e.g. with a new Thunderforest key. */
    fun reloadLayer() {
        layer?.let(::setLayer)
    }

    fun apply(options: MapOptions) {
        val before = this.options
        this.options = options
        if (options.layer != layer) setLayer(options.layer)
        applyMyPosition(options)
        if (options.followMe) myLocation.enableFollowLocation() else myLocation.disableFollowLocation()
        rotation.isEnabled = options.rotation
        if (!options.rotation && before?.rotation == true) view.mapOrientation = 0f
        view.invalidate()
    }

    private fun applyMyPosition(options: MapOptions) {
        if (options.myPosition) myLocation.enableMyLocation() else myLocation.disableMyLocation()
    }

    /** Each layer gets a new provider: osmdroid detaches the old one when another is set. */
    private fun setLayer(name: String) {
        val provider = if (name == MapLayers.MAPSFORGE) offlineProvider() else null
        if (provider != null) {
            view.setTileProvider(provider)
        } else {
            view.setTileProvider(MapTileProviderBasic(context.applicationContext).apply {
                tileSource = MapLayers.online(context, name) ?: TileSourceFactory.MAPNIK
            })
        }
        layer = name
    }

    private fun offlineProvider(): MapsForgeTileProvider? {
        val files = MapUtils.findMapFiles(context).toTypedArray()
        if (files.isEmpty()) return null
        if (!mapsForgeReady) {
            MapsForgeTileSource.createInstance(context.applicationContext as Application)
            mapsForgeReady = true
        }
        val theme = try {
            AssetsRenderTheme(context.assets, "renderthemes/", "rendertheme-v4.xml")
        } catch (e: Exception) {
            SystemLogger.e(TAG, "render theme: $e")
            null
        }
        val source = MapsForgeTileSource.createFromFiles(files, theme, "rendertheme-v4")
        return MapsForgeTileProvider(SimpleRegisterReceiver(context), source, null)
    }

    // ---- private places (the place editor)

    private val placeShapes = ArrayList<Polygon>()
    private var centreCircle: Polygon? = null
    private var centreRadius: Int? = null
    private var outline: Polygon? = null
    private val handles = ArrayList<Marker>()
    private var onTap: ((GeoPoint) -> Unit)? = null

    /** Draws [places] in grey, under the tracks. */
    fun showPlaces(places: List<PrivatePlace>) {
        view.overlays.removeAll(placeShapes.toSet())
        placeShapes.clear()
        for (place in places) {
            val shape = shape(Color.GRAY).apply { points = pointsOf(place) }
            placeShapes += shape
            view.overlays.add(0, shape)
        }
        view.invalidate()
    }

    /**
     * Keeps a circle of [radius] metres at the map's centre, in the app's colour (none if null),
     * and calls [onMove] with the centre after the map moves.
     */
    fun followCentre(radius: Int?, onMove: (GeoPoint) -> Unit) {
        centreRadius = radius
        val circle = centreCircle ?: shape(appColor).also { circle ->
            centreCircle = circle
            view.overlays.add(placeShapes.size, circle)
            view.addMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?) = moved()
                override fun onZoom(event: ZoomEvent?) = moved()
                private fun moved(): Boolean {
                    drawCentreCircle()
                    onMove(GeoPoint(view.mapCenter.latitude, view.mapCenter.longitude))
                    return false
                }
            })
        }
        drawCentreCircle(circle)
    }

    private fun drawCentreCircle(circle: Polygon? = centreCircle) {
        circle ?: return
        val radius = centreRadius
        circle.points = if (radius == null) emptyList()
        else Polygon.pointsAsCircle(GeoPoint(view.mapCenter.latitude, view.mapCenter.longitude), radius.toDouble())
        view.invalidate()
    }

    /** What the user does to the outline's corners on the map. */
    interface OutlineChanges {
        fun moved(index: Int, point: LatLon)
        fun inserted(edge: Int, point: LatLon)
        fun selected(index: Int)
    }

    /**
     * Draws the outline being made: a dot on each corner and a "+" halfway along each edge.
     * A long press on a dot drags the corner; on a "+", it drags out a new corner. A tap on a
     * dot selects it ([selected] is drawn bigger). Empty draws nothing.
     */
    fun showOutline(points: List<LatLon>, selected: Int?, changes: OutlineChanges?) {
        val shape = outline ?: shape(appColor).also { outline = it; view.overlays.add(it) }
        val geo = points.map { GeoPoint(it.lat, it.lon) }
        // two corners show as a line until there's a third
        shape.points = geo
        view.overlays.removeAll(handles.toSet())
        handles.clear()
        if (changes != null) {
            Outlines.midpoints(points).forEachIndexed { edge, middle ->
                handles += handle(middle, plusIcon) { at, done ->
                    shape.points = geo.toMutableList().also { it.add(edge + 1, at) }
                    if (done) changes.inserted(edge, LatLon(at.latitude, at.longitude))
                }
            }
            points.forEachIndexed { index, corner ->
                handles += handle(corner, if (index == selected) selectedIcon else cornerIcon, onTap = { changes.selected(index) }) { at, done ->
                    shape.points = geo.toMutableList().also { it[index] = at }
                    if (done) changes.moved(index, LatLon(at.latitude, at.longitude))
                }
            }
            view.overlays.addAll(handles)
        }
        view.invalidate()
    }

    /** A draggable marker at [point]; [onDrag] gets where it is, and true once it's let go. */
    private fun handle(point: LatLon, icon: Drawable, onTap: (() -> Unit)? = null, onDrag: (GeoPoint, Boolean) -> Unit) =
        Marker(view).apply {
            position = GeoPoint(point.lat, point.lon)
            this.icon = icon
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            infoWindow = null
            isDraggable = true
            setOnMarkerClickListener { _, _ -> onTap?.invoke(); true }
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                override fun onMarkerDragStart(marker: Marker) = Unit
                override fun onMarkerDrag(marker: Marker) {
                    onDrag(marker.position, false)
                    view.invalidate()
                }
                override fun onMarkerDragEnd(marker: Marker) = onDrag(marker.position, true)
            })
        }

    private val density = context.resources.displayMetrics.density
    private val cornerIcon by lazy { dotIcon(radiusDp = 8f, filled = true) }
    private val selectedIcon by lazy { dotIcon(radiusDp = 13f, filled = true) }
    private val plusIcon by lazy { dotIcon(radiusDp = 8f, filled = false) }

    /** A dot (or a ringed "+") in the app's colour, in a 48 dp square so it's easy to touch. */
    private fun dotIcon(radiusDp: Float, filled: Boolean): Drawable {
        val size = (48 * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val c = size / 2f
        val r = radiusDp * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = appColor }
        if (filled) {
            canvas.drawCircle(c, c, r + 2 * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            canvas.drawCircle(c, c, r, paint)
        } else {
            canvas.drawCircle(c, c, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255) })
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * density
            canvas.drawCircle(c, c, r, paint)
            val arm = r * 0.55f
            canvas.drawLine(c - arm, c, c + arm, c, paint)
            canvas.drawLine(c, c - arm, c, c + arm, paint)
        }
        return bitmap.toDrawable(context.resources)
    }

    /** Calls [handler] with the point tapped on the map; null stops. */
    fun onTap(handler: ((GeoPoint) -> Unit)?) {
        if (onTap == null && handler != null) {
            view.overlays.add(0, MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                    val tap = onTap ?: return false
                    p?.let(tap)
                    return true
                }

                override fun longPressHelper(p: GeoPoint?) = false
            }))
        }
        onTap = handler
    }

    /** Shows the whole of [place]. */
    fun showWhole(place: PrivatePlace) {
        val points = pointsOf(place)
        if (view.width == 0) view.post { showWhole(place) }
        // room round it for the zoom buttons, which sit over the bottom of the map
        else view.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), false, (64 * view.resources.displayMetrics.density).toInt())
    }

    /** Moves the map to my position; false if it isn't known yet. */
    fun centreOnMe(): Boolean {
        val me = myLocation.myLocation ?: return false
        view.controller.animateTo(me, maxOf(view.zoomLevelDouble, PLACE_ZOOM), 800L)
        return true
    }

    /** Moves the map to my position once it's known (now, if it is). */
    fun centreOnMeWhenKnown() {
        if (!centreOnMe()) myLocation.runOnFirstFix { view.post { centreOnMe() } }
    }

    private fun pointsOf(place: PrivatePlace): List<GeoPoint> =
        if (place.isOutline) place.outline.orEmpty().map { GeoPoint(it.lat, it.lon) }
        else Polygon.pointsAsCircle(GeoPoint(place.lat, place.lon), place.radius.toDouble())

    private fun shape(color: Int) = Polygon().apply {
        outlinePaint.color = color
        outlinePaint.strokeWidth = 4f
        fillPaint.color = Color.argb(48, Color.red(color), Color.green(color), Color.blue(color))
        // taps go through to the map (a tap inside would otherwise open an empty pop-up)
        setOnClickListener { _, _, _ -> false }
    }

    private fun colorOf(color: String?): Int =
        color?.let { runCatching { (if (it.startsWith("#")) it else "#$it").toColorInt() }.getOrNull() } ?: appColor

    private fun describe(name: String, last: BasicLocation): String = buildString {
        append(name).append('\n').append(dateFormat.format(Date(last.timestamp * 1000)))
        last.altitude?.let { append('\n').append(context.getString(R.string.popup_altitude_value, it)) }
        last.accuracy?.let { append('\n').append(context.getString(R.string.popup_accuracy_value, it)) }
        last.speed?.let { append('\n').append(context.getString(R.string.popup_speed_value, it * 3.6)) }
        last.bearing?.let { append('\n').append(context.getString(R.string.popup_bearing_value, it)) }
        last.satellites?.let { append('\n').append(context.getString(R.string.popup_satellites, it)) }
        last.battery?.let { append('\n').append(context.getString(R.string.popup_battery_value, it)) }
        last.userAgent?.let { append('\n').append(context.getString(R.string.popup_user_agent)).append(" : ").append(it) }
    }

    private fun icon(id: Int): Bitmap = BitmapFactory.decodeResource(context.resources, id).scale(ICON_SIZE, ICON_SIZE)

    /** A marker in the device's colour with its first letter, and a circle for the accuracy. */
    private inner class PinDrawable(letter: String, val tint: Int, val accuracy: Double?) : Drawable() {
        private val bitmap: Bitmap = createBitmap(ICON_SIZE, ICON_SIZE).also { bitmap ->
            val canvas = Canvas(bitmap)
            val tinted = Paint().apply { colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN) }
            canvas.drawBitmap(icon(R.mipmap.ic_marker), 0f, 0f, tinted)
            val text = Paint().apply {
                style = Paint.Style.FILL
                this.color = if (ThemeUtils.isBrightColor(tint)) Color.BLACK else Color.WHITE
                textSize = 35f
                isAntiAlias = true
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(letter, ICON_SIZE / 2f - text.measureText(letter) / 2f, ICON_SIZE / 2f, text)
        }
        private val fill = Paint().apply { style = Paint.Style.FILL; this.color = tint; alpha = 45 }
        private val border = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; this.color = tint; alpha = 180 }
        private val paint = Paint()

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            accuracy?.let {
                val radius = view.projection.metersToPixels(it.toFloat())
                // too small to be worth drawing
                if (radius > 15) {
                    val y = bounds.centerY() + intrinsicHeight / 2f
                    canvas.drawCircle(bounds.centerX().toFloat(), y, radius, fill)
                    canvas.drawCircle(bounds.centerX().toFloat(), y, radius, border)
                }
            }
            canvas.drawBitmap(bitmap, bounds.centerX() - bitmap.width / 2f, bounds.centerY() - bitmap.height / 2f, paint)
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        override fun getIntrinsicWidth() = bitmap.width
        override fun getIntrinsicHeight() = bitmap.height
    }

    private companion object {
        const val TAG = "TrackMap"
        const val ICON_SIZE = 70
        const val PLACE_ZOOM = 16.0

        /** The closest the map zooms by itself; the user can zoom in further. */
        const val AUTO_ZOOM = 17.0
        var mapsForgeReady = false
    }
}
