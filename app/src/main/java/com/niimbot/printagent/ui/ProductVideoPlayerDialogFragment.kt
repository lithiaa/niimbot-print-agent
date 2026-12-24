package com.niimbot.printagent.ui

import android.app.Dialog
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
import androidx.fragment.app.DialogFragment
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosProductRules
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

/** Plays a product video full screen: a POS video streamed by URL, or a local file not yet uploaded. */
@AndroidEntryPoint
class ProductVideoPlayerDialogFragment : DialogFragment() {
    @Inject lateinit var configStore: IntegrationConfigStore

    private var videoView: VideoView? = null
    private var resumePositionMs = 0

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.dialog_product_video_player, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        resumePositionMs = savedInstanceState?.getInt(STATE_POSITION) ?: 0
        val player = view.findViewById<VideoView>(R.id.vv_product_video)
        val progress = view.findViewById<ProgressBar>(R.id.progress_product_video)
        val error = view.findViewById<TextView>(R.id.tv_product_video_error)
        view.findViewById<View>(R.id.btn_product_video_close).setOnClickListener { dismiss() }
        videoView = player

        val uri = videoUri()
        if (uri == null) {
            progress.visibility = View.GONE
            error.visibility = View.VISIBLE
            return
        }
        val controller = MediaController(requireContext()).apply { setAnchorView(player) }
        player.setMediaController(controller)
        player.setOnPreparedListener { mediaPlayer ->
            progress.visibility = View.GONE
            mediaPlayer.isLooping = false
            if (resumePositionMs > 0) player.seekTo(resumePositionMs)
            player.start()
            controller.show(CONTROLLER_TIMEOUT_MS)
        }
        player.setOnErrorListener { _, _, _ ->
            progress.visibility = View.GONE
            error.visibility = View.VISIBLE
            true
        }
        player.setOnCompletionListener { controller.show(0) }
        player.setVideoURI(uri)
    }

    override fun onPause() {
        videoView?.let { player ->
            resumePositionMs = player.currentPosition
            player.pause()
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_POSITION, resumePositionMs)
    }

    override fun onDestroyView() {
        videoView?.stopPlayback()
        videoView = null
        super.onDestroyView()
    }

    private fun videoUri(): Uri? {
        val arguments = requireArguments()
        val reference = arguments.getString(ARG_REFERENCE)?.trim().orEmpty()
        if (reference.isEmpty()) return null
        // POS video URLs are server-relative ("/storage/video-barang/..."), so a leading slash
        // does not mean a local file; only videos picked but not uploaded yet are local.
        if (arguments.getBoolean(ARG_LOCAL_FILE)) {
            val file = File(reference)
            return if (file.isFile) Uri.fromFile(file) else null
        }
        return PosProductRules.resolvePhotoUrl(configStore.getBaseUrl(), reference)?.let(Uri::parse)
    }

    companion object {
        const val TAG = "product_video_player"
        private const val ARG_REFERENCE = "video_reference"
        private const val ARG_LOCAL_FILE = "video_local_file"
        private const val STATE_POSITION = "video_position"
        private const val CONTROLLER_TIMEOUT_MS = 3000

        /** Streams a POS video; [videoUrl] may be absolute or relative to the POS base URL. */
        fun forPosVideo(videoUrl: String) = create(videoUrl, localFile = false)

        /** Plays a video file on this device that has not been uploaded yet. */
        fun forLocalFile(file: File) = create(file.absolutePath, localFile = true)

        private fun create(reference: String, localFile: Boolean) = ProductVideoPlayerDialogFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_REFERENCE, reference)
                putBoolean(ARG_LOCAL_FILE, localFile)
            }
        }
    }
}
