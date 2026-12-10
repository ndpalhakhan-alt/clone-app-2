package com.example.cloneapp

import android.app.Activity
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.database.Cursor
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {

    private val dpm by lazy { getSystemService(DevicePolicyManager::class.java) }
    private val isClone by lazy { dpm.isProfileOwnerApp(packageName) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isClone) {
            val admin = ComponentName(this, AdminReceiver::class.java)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun render() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.fitsSystemWindows = true

        val info = TextView(this)
        info.setPadding(32, 32, 32, 32)
        info.text = if (isClone) "ক্লোন অ্যাপ: ট্যাপ = খুলুন, চেপে ধরুন = মুছুন"
                    else "ক্লোন করতে অ্যাপে ট্যাপ করুন"
        root.addView(info)

        val hasProfile = getSystemService(UserManager::class.java).userProfiles.size > 1
        if (!isClone && !hasProfile) {
            val button = Button(this)
            button.text = "Clone Space তৈরি করুন"
            button.setOnClickListener { createProfile() }
            root.addView(button)
        }

        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != packageName }
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
            .distinctBy { it.packageName }
            .sortedBy { packageManager.getApplicationLabel(it).toString().lowercase() }

        val list = ListView(this)
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
            apps.map { packageManager.getApplicationLabel(it).toString() })

        list.setOnItemClickListener { _, _, position, _ ->
            val pkg = apps[position].packageName
            if (isClone) packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
            else sendToClone(apps[position])
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            if (isClone) startActivity(Intent(Intent.ACTION_DELETE,
                Uri.parse("package:" + apps[position].packageName)))
            isClone
        }
        root.addView(list)
        setContentView(root)
    }

    private fun createProfile() {
        val action = DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE
        if (!dpm.isProvisioningAllowed(action)) {
            toast("এই ফোনে এখন Work Profile তৈরি করা যাচ্ছে না")
            return
        }
        val intent = Intent(action).putExtra(
            DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME,
            ComponentName(this, AdminReceiver::class.java))
        startActivityForResult(intent, 1)
    }

    private fun sendToClone(app: ApplicationInfo) {
        val count = 1 + (app.splitSourceDirs?.size ?: 0)
        val uris = (0 until count).map {
            Uri.parse("content://$packageName.apk/${app.packageName}/$it")
        }
        val clip = ClipData.newRawUri("apk", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }

        val intent = Intent(ACTION_CLONE).addCategory(Intent.CATEGORY_DEFAULT)
        val forwarder = packageManager.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo.packageName != packageName }
        if (forwarder == null) {
            toast("আগে Clone Space তৈরি করুন")
            return
        }
        intent.setClassName(forwarder.activityInfo.packageName, forwarder.activityInfo.name)
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == ACTION_CLONE && isClone) {
            val clip = intent.clipData ?: return
            if (!packageManager.canRequestPackageInstalls()) {
                toast("অনুমতি দিন, তারপর আবার ক্লোন করুন")
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")))
                return
            }
            toast("ক্লোন হচ্ছে, অপেক্ষা করুন...")
            Thread { install((0 until clip.itemCount).map { clip.getItemAt(it).uri }) }.start()
        } else if (intent.action == "INSTALL_STATUS") {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { startActivity(it) }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                toast("ক্লোন সফল হয়েছে")
                render()
            } else {
                toast("ব্যর্থ: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            }
        }
    }

    private fun install(uris: List<Uri>) {
        try {
            val installer = packageManager.packageInstaller
            val id = installer.createSession(PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            installer.openSession(id).use { session ->
                uris.forEachIndexed { i, uri ->
                    contentResolver.openInputStream(uri)!!.use { input ->
                        session.openWrite("$i.apk", 0, -1).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                }
                val callback = Intent(this, MainActivity::class.java).setAction("INSTALL_STATUS")
                val pending = PendingIntent.getActivity(this, id, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runOnUiThread { toast("ত্রুটি: ${e.message}") }
        }
    }
}

class ApkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val (pkg, index) = uri.pathSegments
        val app = context!!.packageManager.getApplicationInfo(pkg, 0)
        val files = listOf(app.sourceDir) + app.splitSourceDirs?.toList().orEmpty()
        return ParcelFileDescriptor.open(
            java.io.File(files[index.toInt()]), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "application/vnd.android.package-archive"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
