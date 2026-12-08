package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast

class AugmentPermissionActivity : Activity() {
    companion object {
        private const val REQ_CODE = 5731
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CODE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CODE && resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, AugmentScanService::class.java).apply {
                putExtra(AugmentScanService.EXTRA_RESULT_CODE, resultCode)
                putExtra(AugmentScanService.EXTRA_DATA, data)
            }
            startForegroundService(svc)
            Toast.makeText(this, "Đã bật Quét Hạng Lõi trong trận!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Chưa cấp quyền ghi màn hình", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
