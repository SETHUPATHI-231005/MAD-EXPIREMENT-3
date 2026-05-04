package com.example.music

import android.app.*
import android.content.ContentUris
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.InputStream

class MusicService : Service(), MediaPlayer.OnPreparedListener, MediaPlayer.OnErrorListener, MediaPlayer.OnCompletionListener {

    private var mediaPlayer: MediaPlayer? = null
    private var songs: List<Song> = emptyList()
    private var songPos = 0
    private val musicBind: IBinder = MusicBinder()

    private val CHANNEL_ID = "MusicPlayerChannel"
    private val NOTIFICATION_ID = 1

    var onSongChanged: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setOnPreparedListener(this@MusicService)
            setOnCompletionListener(this@MusicService)
            setOnErrorListener(this@MusicService)
        }
        createNotificationChannel()
    }

    inner class MusicBinder : Binder() {
        fun getService(): MusicService = this@MusicService
    }

    override fun onBind(intent: Intent): IBinder = musicBind

    override fun onUnbind(intent: Intent): Boolean {
        return true // Allow rebind
    }

    fun setList(theSongs: List<Song>) {
        songs = theSongs
    }

    fun playSong(pos: Int) {
        if (pos < 0 || pos >= songs.size) return
        songPos = pos
        mediaPlayer?.reset()
        val playSong = songs[songPos]
        val trackUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, playSong.id)
        try {
            mediaPlayer?.setDataSource(applicationContext, trackUri)
            mediaPlayer?.prepareAsync()
        } catch (e: Exception) {
            Log.e("MUSIC SERVICE", "Error setting data source", e)
        }
    }

    override fun onPrepared(mp: MediaPlayer) {
        mp.start()
        updateNotification()
        onSongChanged?.invoke()
    }

    override fun onCompletion(mp: MediaPlayer) {
        if (songPos < songs.size - 1) {
            playNext()
        } else {
            playSong(0)
        }
    }

    override fun onError(mp: MediaPlayer, what: Int, extra: Int): Boolean {
        mp.reset()
        return false
    }

    fun playPrev() {
        if (songs.isEmpty()) return
        songPos--
        if (songPos < 0) songPos = songs.size - 1
        playSong(songPos)
    }

    fun playNext() {
        if (songs.isEmpty()) return
        songPos++
        if (songPos >= songs.size) songPos = 0
        playSong(songPos)
    }

    fun pausePlayer() {
        mediaPlayer?.pause()
        updateNotification()
        onSongChanged?.invoke()
    }

    fun go() {
        mediaPlayer?.start()
        updateNotification()
        onSongChanged?.invoke()
    }

    fun isPlaying(): Boolean = mediaPlayer?.isPlaying ?: false

    fun getCurrentSong(): Song? = if (songs.isNotEmpty() && songPos >= 0 && songPos < songs.size) songs[songPos] else null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Music Player"
            val descriptionText = "Controls for music player"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val song = getCurrentSong() ?: return
        
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        val playPauseIcon = if (isPlaying()) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseAction = if (isPlaying()) "PAUSE" else "RESUME"
        
        val prevIntent = Intent(this, MusicService::class.java).apply { action = "PREV" }
        val prevPendingIntent = PendingIntent.getService(this, 0, prevIntent, PendingIntent.FLAG_IMMUTABLE)

        val nextIntent = Intent(this, MusicService::class.java).apply { action = "NEXT" }
        val nextPendingIntent = PendingIntent.getService(this, 0, nextIntent, PendingIntent.FLAG_IMMUTABLE)

        val playPauseIntent = Intent(this, MusicService::class.java).apply { action = playPauseAction }
        val playPausePendingIntent = PendingIntent.getService(this, 0, playPauseIntent, PendingIntent.FLAG_IMMUTABLE)

        val albumArt = getAlbumArt(song.albumId)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(song.title)
            .setContentText(song.artist)
            .setLargeIcon(albumArt)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevPendingIntent)
            .addAction(playPauseIcon, playPauseAction, playPausePendingIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextPendingIntent)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying())
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "PREV" -> playPrev()
            "NEXT" -> playNext()
            "PAUSE" -> pausePlayer()
            "RESUME" -> go()
        }
        return START_STICKY
    }

    private fun getAlbumArt(albumId: Long): Bitmap? {
        return try {
            val sArtworkUri = Uri.parse("content://media/external/audio/albumart")
            val uri = ContentUris.withAppendedId(sArtworkUri, albumId)
            val input: InputStream? = contentResolver.openInputStream(uri)
            BitmapFactory.decodeStream(input)
        } catch (e: Exception) {
            null
        }
    }

    override fun onDestroy() {
        mediaPlayer?.stop()
        mediaPlayer?.release()
        super.onDestroy()
    }
}
