/** phiola/Android
2022, Simon Zolin */

package com.github.stsaz.phiola;

import androidx.annotation.NonNull;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import java.util.Timer;
import java.util.TimerTask;

class Core extends Util {
	private static Core instance;
	private int refcount;

	private static final String TAG = "phiola.Core";
	private static final String CONF_FN = "phiola-user.conf";
	static String PUB_DATA_DIR = "phiola";

	GUI gui;
	private Queue qu;
	Track track;
	private SysAudio sysaudio;
	Phiola phiola;
	UtilNative util;
	private Conf conf;
	Handler tq;
	private Runnable delayed_abandon_focus;
	private boolean transient_pause;

	String storage_path;
	String[] storage_paths;
	String work_dir;
	Context context;
	CoreSettings setts;
	PlaySettings play;
	RecSettings rec;
	ConvertSettings convert;

	static Core getInstance() {
		instance.dbglog(TAG, "getInstance");
		instance.refcount++;
		return instance;
	}

	static Core init_once(Context ctx) {
		if (instance == null) {
			if (BuildConfig.DEBUG)
				PUB_DATA_DIR = "phiola-dbg";
			Core c = new Core();
			c.refcount = 1;
			c.init(ctx);
			instance = c;
			return c;
		}
		return getInstance();
	}

	private void init(@NonNull Context ctx) {
		dbglog(TAG, "init");
		context = ctx;
		work_dir = ctx.getFilesDir().getPath();
		storage_path = Environment.getExternalStorageDirectory().getPath();
		storage_paths = system_storage_dirs(ctx);

		tq = new Handler(Looper.getMainLooper());
		phiola = new Phiola(ctx.getAssets());
		conf = new Conf(phiola);
		util = new UtilNative(phiola);
		util.storagePaths(storage_paths);
		setts = new CoreSettings(this);
		play = new PlaySettings(this);
		rec = new RecSettings(this);
		convert = new ConvertSettings(this);
		gui = new GUI(this);
		track = new Track(this);
		qu = new Queue(this);

		sysaudio = new SysAudio(this, new SysAudio.Callback() {
				public void audio_focus(int event) {
					switch (event) {
						case AudioManager.AUDIOFOCUS_LOSS:
							sysaudio.audio_focus_abandon();
							track.stop();
							break;

						case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
						case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
							if (track.state() == Track.STATE_PLAYING) {
								transient_pause = true;
								track.pause();
							}
							break;

						case AudioManager.AUDIOFOCUS_GAIN:
							if (transient_pause) {
								transient_pause = false;
								track.unpause();
							}
							break;
					}
				}

				public void becoming_noisy() {
					track.pause();
				}
			});
		delayed_abandon_focus = sysaudio::audio_focus_abandon;

		phiola.setCallbacks(new Phiola.Callbacks() {
				public void play_new(Phiola.Meta meta) {
					dbglog(TAG, "Callbacks.play_new()");
					tq.post(() -> {
							tq.removeCallbacks(delayed_abandon_focus);
							if (sysaudio.audio_focus_request()) {
								track.play_on_create(meta);
								if (play.play_min_system)
									PlaySvc.start_once(context);
							}
						});
				}

				public void play_fin(int status) {
					dbglog(TAG, "Callbacks.play_fin()");
					tq.post(() -> {
							track.play_on_close(status);
							if ((status & Phiola.PCS_STOP) != 0)
								tq.postDelayed(delayed_abandon_focus, 1000);
						});
				}

				public void play_update(long pos_msec) {
					dbglog(TAG, "Callbacks.play_update()");
					tq.post(() -> {
							track.play_on_update(pos_msec);
						});
				}

				// Main -> Track -> phiola
				// phiola -[Callbacks]-> Core -[TQ]-> Main
				public void recording(int mode, int code, String filename) {
					dbglog(TAG, "Callbacks.recording() mode:%d code:%d", mode, code);
					tq.post(() -> { rec_finished(mode, code, filename); });
				}

				public void convert_fin(int index, int code, String filename) {
					dbglog(TAG, "Callbacks.convert_fin() index:%d code:%d", index, code);
					tq.post(() -> {
						if (!gui.state_test(GUI.STATE_TRIM_NFY))
							return;
						gui.state_update(GUI.STATE_TRIM_NFY, 0);
						if (ev_obs != null)
							ev_obs.conv_fin(code, filename);
					});
				}
			});

		loadconf();
		qu.load();
		conf_apply();
		gui.lists_number(qu.number());
	}

	void unref() {
		dbglog(TAG, "unref(): %d", refcount);
		refcount--;
	}

	void close() {
		dbglog(TAG, "close(): %d", refcount);
		if (--refcount != 0)
			return;
		instance = null;
		qu.close();
		sysaudio.uninit();
		phiola.destroy();
	}

	public boolean rec_start(int flags) {
		if (track.rec_start(flags) == null)
			return false;
		int old = gui.state_update(GUI.STATE_RECORDING, GUI.STATE_RECORDING);
		if ((old & GUI.STATE_CONVERTING) == 0)
			context.startService(new Intent(context, RecSvc.class));
		return true;
	}

	public void rec_radio_start() {
		track.rec_radio();
		int n = GUI.STATE_RECORDING | GUI.STATE_REC_RADIO;
		gui.state_update(n, n);
	}

	private void rec_finished(int mode, int code, String filename) {
		int old = gui.state_update(GUI.STATE_RECORDING | GUI.STATE_REC_RADIO | GUI.STATE_REC_PAUSED, 0);

		if (code == 0 && rec.rec_list_add)
			qu.current_add(filename, 0);

		if (mode == 0) {
			track.record_stop(true);
			if ((old & GUI.STATE_CONVERTING) == 0)
				context.stopService(new Intent(context, RecSvc.class));
		}
		if (ev_obs != null)
			ev_obs.rec_fin(code, filename);
	}

	interface EventObserver {
		void event(int code);
		void rec_fin(int code, String filename);
		void conv_fin(int code, String filename);
	}
	EventObserver ev_obs;

	static final int
		EV_CONV_BEGIN = 1,
		EV_CONV_END = 2,
		EV_CONV_DISMISS = 3,
		EV_TRIM_DISMISS = 4;

	public void event(int ev) {
		dbglog(TAG, "event: %d", ev);
		int old, qi;
		int mask = GUI.STATE_RECORDING | GUI.STATE_REC_RADIO;
		switch (ev) {
		case EV_CONV_BEGIN:
			old = gui.state_update(GUI.STATE_CONVERTING, GUI.STATE_CONVERTING);
			if ((old & mask) != GUI.STATE_RECORDING)
				context.startService(new Intent(context, RecSvc.class));
			boolean trim = (old & GUI.STATE_TRIMMING) != 0;
			if (!trim) {
				qi = qu.convert_index();
				qu.switch_list(qi);
			}
			gui.state_update(GUI.STATE_TRIM_NFY, (trim) ? GUI.STATE_TRIM_NFY : 0);
			break;

		case EV_CONV_END:
			old = gui.state_update(GUI.STATE_CONVERTING | GUI.STATE_TRIMMING, 0);
			if ((old & mask) != GUI.STATE_RECORDING)
				context.stopService(new Intent(context, RecSvc.class));
			if ((old & GUI.STATE_TRIMMING) != 0) {
				qi = qu.convert_list_close();
				gui.list_closed(qi);
			}
			break;

		case EV_CONV_DISMISS:
			qi = qu.convert_list_close();
			gui.list_closed(qi);
			break;

		case EV_TRIM_DISMISS:
			gui.state_update(GUI.STATE_TRIMMING, 0);
			qi = qu.convert_list_close();
			gui.list_closed(qi);
			break;
		}

		if (ev_obs != null)
			ev_obs.event(ev);
	}

	boolean sys_permisson_request(Activity activity, String[] perms, int code, int ext_stg_mgr_req_code) {
		boolean r = true;

		for (String p : perms) {
			if (ActivityCompat.checkSelfPermission(activity, p) != PackageManager.PERMISSION_GRANTED) {
				ActivityCompat.requestPermissions(activity, perms, code);
				r = false;
				break;
			}
		}

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			if (ext_stg_mgr_req_code != 0 && !Environment.isExternalStorageManager()) {
				Intent it = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + BuildConfig.APPLICATION_ID));
				ActivityCompat.startActivityForResult(activity, it, ext_stg_mgr_req_code, null);
				r = false;
			}
		}

		return r;
	}

	String notif_channel_create(String id, String name) {
		NotificationManager mgr = (NotificationManager)context.getSystemService(context.NOTIFICATION_SERVICE);
		NotificationChannel chan = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW);
		mgr.createNotificationChannel(chan);
		return id;
	}

	Queue queue() {
		return qu;
	}

	private String conf_file_name() { return work_dir + "/" + CONF_FN; }

	void saveconf() {
		StringBuilder sb = new StringBuilder();
		sb.append(this.setts.conf_write());
		sb.append(this.play.conf_write());
		sb.append(this.rec.conf_write());
		sb.append(this.convert.conf_write());
		sb.append(qu.conf_write());
		sb.append(gui.conf_write());
		dbglog(TAG, "%s", sb.toString());

		conf.confWrite(conf_file_name(), sb.toString().getBytes());
	}

	private void loadconf() {
		if (conf.confRead(conf_file_name())) {
			setts.conf_load(conf);
			play.conf_load(conf);
			rec.conf_load(conf);
			convert.conf_load(conf);
			qu.conf_load(conf);
			gui.conf_load(conf);
			conf.reset();
		}

		setts.normalize();
		play.normalize();
		rec.normalize();
		convert.normalize();
		qu.conf_normalize();
	}

	void conf_apply() {
		Phiola.Config c = new Phiola.Config();
		c.codepage = setts.codepage;
		c.equalizer = (play.equalizer_enabled) ? play.equalizer : null;
		c.queue_flags = qu.flags;
		c.auto_seek = play.auto_skip_head.val;
		c.auto_until = play.auto_skip_tail.val;
		c.deprecated_mods = setts.deprecated_mods;
		phiola.setConfig(0, c);
	}

	void clipboard_text_set(Context ctx, String s) {
		ClipboardManager cm = (ClipboardManager)ctx.getSystemService(Context.CLIPBOARD_SERVICE);
		ClipData cd = ClipData.newPlainText("", s);
		cm.setPrimaryClip(cd);
	}

	static class CoreTimer {
		Timer t;
	}

	interface TimerFunc {
		void run();
	}

	CoreTimer timer(int period_msec, TimerFunc cb) {
		CoreTimer t = new CoreTimer();
		t.t = new Timer();
		t.t.schedule(new TimerTask() {
				public void run() {
					tq.post(() -> cb.run());
				}
			}, period_msec, period_msec);
		return t;
	}

	void timer_stop(CoreTimer t) {
		t.t.cancel();
		t.t = null;
	}

	void errlog(String mod, String fmt, Object... args) {
		Log.e(mod, String.format("%s: %s", mod, String.format(fmt, args)));
		UIUtil.msg_show(context, fmt, args);
	}

	void dbglog(String mod, String fmt, Object... args) {
		if (BuildConfig.DEBUG)
			Log.d(mod, String.format("%s: %s", mod, String.format(fmt, args)));
	}

	// enum PHI_E
	private static final int[] phi_errors = {
		0,								// PHI_E_OK
		R.string.err_phi_nosrc,			// PHI_E_NOSRC
		R.string.err_phi_dstexist,		// PHI_E_DSTEXIST
		R.string.err_phi_unkifmt,		// PHI_E_UNKIFMT
		R.string.err_phi_audio_input,	// PHI_E_AUDIO_INPUT
		R.string.err_phi_cancelled,		// PHI_E_CANCELLED
		R.string.err_phi_aconv,			// PHI_E_ACONV
		R.string.err_phi_out_fmt,		// PHI_E_OUT_FMT
	};

	String errstr(int e) {
		if (e == 0)
			return "";
		if ((e & 0x80000000) != 0) // PHI_E_SYS
			return "System";
		if (e < phi_errors.length)
			return context.getString(phi_errors[e]);
		return "Other";
	}
}
