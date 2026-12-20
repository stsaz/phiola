/** phiola/Android
2022, Simon Zolin */

package com.github.stsaz.phiola;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SearchView;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.io.File;

import com.github.stsaz.phiola.databinding.MainBinding;

public class MainActivity extends AppCompatActivity {
	private static final String TAG = "phiola.MainActivity";

	private Core core;
	private GUI gui;
	private Queue queue;
	private QueueNotify quenfy;
	private Track track;
	private PlaybackObserver trk_nfy;
	private TrackCtlIf trackctl;
	private long total_dur_msec;
	private int view_prev = GUI.V_EXPLORER;

	private MLib library;
	private Explorer explorer;
	private PlaylistAdapter pl_adapter;
	private PopupMenu mfile, mlist, mitem;
	private int item_menu_qi;
	private int ui_state;

	private MainBinding b;

	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		init_mods();
		b = MainBinding.inflate(getLayoutInflater());
		init_ui();
		init_system();

		b.list.setAdapter(pl_adapter);
		b.list.setItemAnimator(null);

		if (gui.cur_path.isEmpty())
			gui.cur_path = core.storage_path;

		intent_process();
	}

	protected void onStart() {
		super.onStart();
		core.dbglog(TAG, "onStart()");

		core.ev_obs = new Core.EventObserver() {
			public void event(int ev) { core_event(ev); }
			public void rec_fin(int code, String filename) { rec_finished(code, filename); }
			public void conv_fin(int code, String filename) { trim_finished(code, filename); }
		};
		queue.nfy_add(quenfy);
		track.observer_add(trk_nfy);

		show_ui();

		// If already playing - get in sync
		track.observer_notify(trk_nfy);

		list_on_change(QueueNotify.UPDATE, -1);
	}

	protected void onStop() {
		core.dbglog(TAG, "onStop()");
		track.observer_rm(trk_nfy);
		queue.nfy_rm(quenfy);
		core.ev_obs = null;
		queue.saveconf();
		list_leave();
		core.saveconf();
		super.onStop();
	}

	public void onDestroy() {
		core.dbglog(TAG, "onDestroy()");
		trackctl.close();
		core.close();
		super.onDestroy();
	}

	protected void onNewIntent(Intent intent) {
		core.dbglog(TAG, "onNewIntent()");
		super.onNewIntent(intent);
		setIntent(intent);
		intent_process();
	}

	public boolean onCreateOptionsMenu(Menu menu) {
		b.toolbar.inflateMenu(R.menu.menu);
		b.toolbar.setOnMenuItemClickListener(this::onOptionsItemSelected);
		return true;
	}

	public boolean onOptionsItemSelected(@NonNull MenuItem item) {
		if (!menu_main_click(item))
			return super.onOptionsItemSelected(item);
		return true;
	}

	private boolean menu_main_click(MenuItem item) {
		switch (item.getItemId()) {
		case R.id.action_settings:
			startActivity(new Intent(this, SettingsActivity.class));  break;

		case R.id.action_play_auto_stop:
			play_auto_stop();  break;

		case R.id.action_file_menu_show:
			menu_file_show();  break;

		case R.id.action_list_menu_show:
			menu_list_show();  break;

		case R.id.action_rec_info_show:
			rec_info_show();  break;

		case R.id.action_about:
			new About().show(this, core);  break;

		default:
			return false;
		}
		return true;
	}

	private boolean menu_file_click(MenuItem item) {
		String url = track.cur_url();

		switch (item.getItemId()) {
		case R.id.action_file_tags_show:
			file_tags_show();
			return true;
		}

		if (!url.startsWith("/")) {
			if (!url.isEmpty())
				core.errlog(TAG, "Not a local file: %s", url);
			else
				UIUtil.msg_show(this, "Please start playback first");
			return false;
		}

		switch (item.getItemId()) {
		case R.id.action_file_convert:
			file_convert(); break;

		case R.id.action_file_trim:
			file_trim();  break;

		case R.id.action_file_share:
			file_share(url);  break;

		case R.id.action_file_showcur:
			explorer_file_current_show();  break;

		case R.id.action_file_del:
			file_del_cur();  break;

		case R.id.action_file_move:
			file_move(null, queue.active_pos());  break;

		case R.id.action_list_showcur: {
			if (gui.view != GUI.V_PLAYLIST)
				plist_click();
			int pos = queue.active_pos();
			if (pos >= 0)
				b.list.scrollToPosition(pos);
			break;
		}

		case R.id.action_list_rm:
			list_rm();  break;

		default:
			return false;
		}
		return true;
	}

	private void menu_file_show() {
		if (mfile == null) {
			mfile = new PopupMenu(this, findViewById(R.id.action_file_menu_show));
			mfile.getMenuInflater().inflate(R.menu.file, mfile.getMenu());
			mfile.setOnMenuItemClickListener(this::menu_file_click);
		}
		mfile.show();
	}

	private boolean menu_list_click(MenuItem item) {
		switch (item.getItemId()) {
		case R.id.action_list_new:
			list_new(null);  break;

		case R.id.action_list_close:
			list_close();  break;

		case R.id.action_list_add:
			list_add_show();  break;

		case R.id.action_list_rm_non_existing:
			queue.current_remove_multi(Phiola.QUCOM_REMOVE_NON_EXISTING);  break;

		case R.id.action_list_rm_non_unique:
			queue.current_remove_multi(Phiola.QUCOM_REMOVE_NON_UNIQUE);  break;

		case R.id.action_list_rm_dups:
			queue.current_remove_multi(Phiola.QUCOM_REMOVE_DUPS);  break;

		case R.id.action_list_clear:
			list_clear();  break;

		case R.id.action_list_save:
			list_save();  break;

		case R.id.action_list_rename:
			list_rename();  break;

		case R.id.action_list_sort:
			list_sort_menu_show();  break;

		case R.id.action_move_left: {
			int i = queue.current_move_left();
			if (i >= 0) {
				gui.list_swap(i, i + 1);
				bplaylist_text(i);
			}
			break;
		}

		case R.id.action_list_convert:
			list_convert();  break;

		case R.id.action_list_fmove:
			list_files_move();  break;

		case R.id.action_list_read_meta:
			queue.current_read_meta();  break;

		default:
			return false;
		}
		return true;
	}

	private void menu_list_show() {
		if (mlist == null) {
			mlist = new PopupMenu(this, findViewById(R.id.action_list_menu_show));
			mlist.getMenuInflater().inflate(R.menu.list, mlist.getMenu());
			mlist.setOnMenuItemClickListener(this::menu_list_click);
		}
		mlist.show();
	}

	private PopupMenu mlist_sort;
	private static final int[] mlist_sort_data = {
		Phiola.QU_SORT_FILENAME,	R.string.mlist_sort_filename,
		Phiola.QU_SORT_FILESIZE,	R.string.mlist_sort_filesize,
		Phiola.QU_SORT_FILEDATE,	R.string.mlist_sort_filedate,
		Phiola.QU_SORT_RANDOM,		R.string.mlist_shuffle,
		Phiola.QU_SORT_TAG_ARTIST,	R.string.mlist_sort_tag_artist,
		Phiola.QU_SORT_TAG_DATE,	R.string.mlist_sort_tag_date,
	};
	private void list_sort_menu_show() {
		if (mlist_sort == null) {
			mlist_sort = new PopupMenu(this, findViewById(R.id.action_list_menu_show));
			mlist_sort.setOnMenuItemClickListener((item) -> {
					queue.current_sort(item.getItemId());
					return true;
				});
			for (int i = 0;  i < mlist_sort_data.length;  i += 2) {
				mlist_sort.getMenu().add(0, mlist_sort_data[i], 0, getString(mlist_sort_data[i+1]));
			}
		}
		mlist_sort.show();
	}

	private boolean menu_item_click(MenuItem item) {
		String url = queue.visible_url(item_menu_qi);

		switch (item.getItemId()) {

		case R.id.action_list_remove:
			queue.current_remove(item_menu_qi);
			return true;

		case R.id.action_file_show_info:
			file_tags_show_sel(item_menu_qi);
			return true;

		case R.id.action_list_next_add_sel:
			list_next_add(url);
			return true;
		}

		if (!url.startsWith("/")) {
			core.errlog(TAG, "Not a local file: %s", url);
			return false;
		}

		switch (item.getItemId()) {

		case R.id.action_file_explore:
			explorer_file_show(queue.visible_url(item_menu_qi));  break;

		case R.id.action_file_delete:
			file_delete_ask(FD_VISIBLE, item_menu_qi, url);  break;

		case R.id.action_file_move:
			file_move(url, item_menu_qi);  break;

		case R.id.action_file_rename:
			file_rename_ask(url, item_menu_qi);  break;

		default:
			return false;
		}
		return true;
	}

	private void menu_item_show(int i) {
		item_menu_qi = i;
		if (mitem == null) {
			mitem = new PopupMenu(this, b.lname);
			mitem.getMenuInflater().inflate(R.menu.item, mitem.getMenu());
			mitem.setOnMenuItemClickListener(this::menu_item_click);
		}
		mitem.show();
	}

	private int menu_explorer_index;
	private PopupMenu menu_explorer;

	private boolean menu_explorer_click(MenuItem item) {
		int cmd;
		switch (item.getItemId()) {

		case R.id.action_explorer_add_cur:
			cmd = EC_ADD_CUR;  break;

		case R.id.action_explorer_add_new:
			cmd = EC_ADD_NEW;  break;

		default:
			return false;
		}

		if (gui.view == GUI.V_EXPLORER)
			explorer_cmd(cmd, menu_explorer_index);
		else
			library_cmd(cmd, menu_explorer_index);
		return true;
	}

	private void menu_explorer_show(int i) {
		menu_explorer_index = i;
		if (menu_explorer == null) {
			menu_explorer = new PopupMenu(this, b.lname);
			menu_explorer.getMenuInflater().inflate(R.menu.explorer, menu_explorer.getMenu());
			menu_explorer.setOnMenuItemClickListener(this::menu_explorer_click);
		}
		menu_explorer.show();
	}

	private static final int
		REQUEST_PERM_READ_STORAGE = 1,
		REQUEST_PERM_RECORD = 2;

	/** Called by OS with the result of requestPermissions(). */
	public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
		super.onRequestPermissionsResult(requestCode, permissions, grantResults);
		if (grantResults.length != 0)
			core.dbglog(TAG, "onRequestPermissionsResult: %d: %d", requestCode, grantResults[0]);
	}

	static final int
		REQUEST_STORAGE_ACCESS = 1;

	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		core.dbglog(TAG, "onActivityResult: requestCode:%d resultCode:%d", requestCode, resultCode);
		super.onActivityResult(requestCode, resultCode, data);
	}

	private void init_system() {
	}

	private void intent_process() {
		String ia = getIntent().getAction();
		if (ia == null)
			return;

		if (ia.equals(Intent.ACTION_VIEW)) {
			// Add file to the playlist and start playback if executed from an external file manager app
			String fn = getIntent().getData().getPath();
			core.dbglog(TAG, "Intent.ACTION_VIEW: %s", fn);
			fn = Util.path_real(fn, core.storage_paths);
			if (fn != null)
				explorer_event(fn, EC_ADD_PLAY);

		} else if (ia.equals(MediaStore.Audio.Media.RECORD_SOUND_ACTION)) {
			// Start recording by another app's request
			core.dbglog(TAG, "MediaStore.Audio.Media.RECORD_SOUND_ACTION");
			if (gui.record_mode != GUI.RECMODE_MIC) {
				core.errlog(TAG, "Can not record in this UI configuration.  Please set `Record from Mic` control button.");

			} else if (gui.state_test(GUI.STATE_RECORDING)) {
				core.errlog(TAG, "Can not start new recording.  Please stop previous recording.");

			} else {
				gui.rec_ext_app = true;
				rec_start();
			}

		} else if (ia.equals("com.github.stsaz.phiola.RECORD_STOP")) {
			// Stop recording by another app's request
			core.dbglog(TAG, "RECORD_STOP");
			if (gui.state_test(GUI.STATE_RECORDING))
				track.record_stop(false);
		}
	}

	private boolean user_ask_storage() {
		String[] perms = new String[]{};
		if (Build.VERSION.SDK_INT < 30) {
			perms = new String[]{
				Manifest.permission.READ_EXTERNAL_STORAGE,
				Manifest.permission.WRITE_EXTERNAL_STORAGE,
			};
		}
		return core.sys_permisson_request(this, perms, REQUEST_PERM_READ_STORAGE, REQUEST_STORAGE_ACCESS);
	}

	private boolean user_ask_record() {
		String[] perms = new String[]{
			Manifest.permission.RECORD_AUDIO,
		};

		if (Build.VERSION.SDK_INT >= 33) {
			perms = new String[]{
				Manifest.permission.RECORD_AUDIO,
				Manifest.permission.POST_NOTIFICATIONS,
			};
		}

		if (Build.VERSION.SDK_INT < 30) {
			perms = new String[]{
				Manifest.permission.RECORD_AUDIO,
				Manifest.permission.WRITE_EXTERNAL_STORAGE,
			};
		}
		return core.sys_permisson_request(this, perms, REQUEST_PERM_RECORD, REQUEST_STORAGE_ACCESS);
	}

	/** Initialize core and modules */
	private void init_mods() {
		core = Core.init_once(getApplicationContext());
		core.dbglog(TAG, "init_mods()");

		gui = core.gui;
		queue = core.queue();
		quenfy = new QueueNotify() {
			public void on_change(int how, int pos) {
				list_on_change(how, pos);
			}
		};
		track = core.track;
		trk_nfy = new PlaybackObserver() {
			public void opened(TrackHandle t) { track_opening(t); }
			public void close(TrackHandle t) { track_closing(t); }
			public void closed(TrackHandle t) { track_closed(t); }
			public void process(TrackHandle t) { track_update(t); }
		};
		if (core.play.play_min_system)
			trackctl = new TrackCtlDirect(core, this);
		else
			trackctl = new TrackCtlSys(core, this);
	}

	/** Set UI objects and register event handlers */
	private void init_ui() {
		setContentView(b.getRoot());

		setSupportActionBar(b.toolbar);

		int mode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
		if (gui.theme == GUI.THM_DARK)
			mode = AppCompatDelegate.MODE_NIGHT_YES;
		AppCompatDelegate.setDefaultNightMode(mode);

		explorer = new Explorer(core);
		library = new MLib(core);

		b.lname.setOnClickListener((v) -> file_tags_show());

		b.brec.setOnClickListener((v) -> {
				if (gui.playback_marker_show)
					playback_marker_jump();
				else if (gui.record_mode == GUI.RECMODE_RADIO)
					rec_radio_start_stop();
				else if (core.rec.rec_longclick)
					rec_pause_toggle();
				else
					rec_start_stop();
			});
		b.brec.setOnLongClickListener((v) -> {
				if (gui.playback_marker_show)
					playback_marker_set();
				else if (gui.record_mode == GUI.RECMODE_RADIO)
					;
				else if (core.rec.rec_longclick)
					rec_start_stop();
				return true;
			});

		b.bplay.setOnClickListener((v) -> play_pause_click());

		b.bprev.setOnClickListener((v) -> trackctl.prev());
		b.bprev.setOnLongClickListener((v) -> {
				seek_back();
				return true;
			});

		b.bnext.setOnClickListener((v) -> trackctl.next());
		b.bnext.setOnLongClickListener((v) -> {
				seek_fwd();
				return true;
			});

		b.bexplorer.setOnClickListener((v) -> explorer_click());

		b.bplaylist.setOnClickListener((v) -> plist_click());
		b.bplaylist.setOnLongClickListener((v) -> {
				list_menu_show();
				return true;
			});
		b.bplaylist.setChecked(true);
		bplaylist_text(queue.current_index());

		b.seekbar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			int val; // last value

			public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
				if (fromUser)
					val = progress;
			}

			public void onStartTrackingTouch(SeekBar seekBar) {
				val = -1;
			}

			public void onStopTrackingTouch(SeekBar seekBar) {
				if (val != -1)
					seek(val);
			}
		});

		b.tfilter.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
			public boolean onQueryTextSubmit(String query) {
				return true;
			}

			public boolean onQueryTextChange(String newText) {
				list_filter(newText);
				return true;
			}
		});

		b.list.setLayoutManager(new LinearLayoutManager(this));
		pl_adapter = new PlaylistAdapter(core, this, new PlaylistViewHolder.Parent() {

				public int count() {
					if (gui.view == GUI.V_EXPLORER)
						return explorer.count();
					else if (gui.view == GUI.V_LIBRARY)
						return library.count();
					return queue.visible_items();
				}

				public String display_line(int pos) {
					if (gui.view == GUI.V_EXPLORER)
						return explorer.display_line(pos);
					else if (gui.view == GUI.V_LIBRARY)
						return library.display_line(pos);
					return queue.display_line(pos);
				}

				public void on_click(int i) {
					if (gui.view == GUI.V_EXPLORER)
						explorer_cmd(EC_ADD_PLAY, i);
					else if (gui.view == GUI.V_LIBRARY)
						library_cmd(EC_ADD_PLAY, i);
					else
						queue.visible_play(i);
				}

				public void on_longclick(int i) {
					if (gui.view == GUI.V_EXPLORER
						|| gui.view == GUI.V_LIBRARY)
						menu_explorer_show(i);
					else
						menu_item_show(i);
				}
			});
	}

	private void show_ui() {
		if (gui.view == GUI.V_PLAYLIST) {
			list_show();
		} else {
			if (gui.view == GUI.V_LIBRARY)
				gui.view = GUI.V_EXPLORER;
			else if (gui.view == GUI.V_EXPLORER)
				gui.view = GUI.V_LIBRARY;
			explorer_click();
		}

		b.brec.setVisibility((gui.record_mode == GUI.RECMODE_HIDE) ? View.INVISIBLE : View.VISIBLE);
		if (gui.playback_marker_show)
			b.brec.setImageResource(R.drawable.ic_replay);
		else if (gui.record_mode == GUI.RECMODE_RADIO)
			b.brec.setImageResource(R.drawable.outline_arrow_circle_down);
		else
			b.brec.setImageResource(R.drawable.ic_rec);

		if (gui.filter_hide)
			b.tfilter.setVisibility(View.INVISIBLE);

		color_apply();

		rec_state_set(gui.state_test(GUI.STATE_RECORDING));
		state_set(gui.state);
		bplaylist_text(queue.current_index());
	}

	private void color_apply() {
		if (gui.main_color < 0) return;

		int argb = 0xff000000 | gui.main_color;

		b.lname.setTextColor(argb);

		b.seekbar.getProgressDrawable().setColorFilter(argb, PorterDuff.Mode.SRC_IN);
		b.seekbar.getThumb().setColorFilter(argb, PorterDuff.Mode.SRC_IN);

		ColorStateList csl = ColorStateList.valueOf(argb);
		b.brec.setImageTintList(csl);
		b.bplay.setImageTintList(csl);
		b.bnext.setImageTintList(csl);
		b.bprev.setImageTintList(csl);
	}

	// [Playing]
	// [PLA,STP,REC|RPA,CON]
	private String state_flags(int st) {
		if ((st & (GUI.STATE_PLAYING | GUI.STATE_RECORDING | GUI.STATE_CONVERTING)) == 0)
			return "";

		String s = "[";

		if ((st & GUI.STATE_PLAYING) != 0) {
			if (st == GUI.STATE_PLAYING)
				s += getString(R.string.main_st_playing);
			else
				s += "PLA";

			if ((st & GUI.STATE_AUTO_STOP) != 0)
				s += ",STP";
		}

		if ((st & GUI.STATE_RECORDING) != 0) {
			if ((st & GUI.STATE_PLAYING) != 0)
				s += ",";
			if ((st & GUI.STATE_REC_PAUSED) != 0)
				s += "RPA";
			else
				s += "REC";
		}

		if ((st & GUI.STATE_CONVERTING) != 0) {
			if ((st & (GUI.STATE_PLAYING | GUI.STATE_RECORDING)) != 0)
				s += ",";
			s += "CON";
		}

		s += "]";
		return s;
	}

	private void state(int mask, int val) { state_f(mask, val, false); }
	private void state_f(int mask, int val, boolean force) {
		int old = gui.state_update(mask, val);
		int st = (old & ~mask) | val;
		if (!force && st == old)
			return;
		state_set(st);
	}

	private void state_set(int st) {
		String title = "φphiola";
		getSupportActionBar().setTitle(String.format("%s %s", title, state_flags(st)));

		if ((st & GUI.MASK_PLAYBACK) != (this.ui_state & GUI.MASK_PLAYBACK)) {
			int play_icon = R.drawable.ic_play;
			int play_description = R.string.bplay;
			if ((st & GUI.STATE_PLAYING) != 0) {
				play_icon = R.drawable.ic_pause;
				play_description = R.string.bpause;
			}
			b.bplay.setImageResource(play_icon);
			b.bplay.setContentDescription(getString(play_description));
		}

		this.ui_state = st;
	}

	private void core_event(int ev) {
		switch (ev) {
		// Note: EV_CONV_BEGIN is received here only during 'file trim' path,
		//  because MainActivity is stopped when starting normal conversion.
		case Core.EV_CONV_BEGIN:
		case Core.EV_CONV_END:
			state_set(gui.state);  break;
		}
	}

	// RECORDING

	/** Start recording */
	private void rec_start() {
		if (!user_ask_record()) {
			core.errlog(TAG, "No permissions for recording or notifications");
			return;
		}

		if (core.rec_start((gui.rec_ext_app) ? Track.RECF_EXPORT : 0)) {
			rec_state_set(true);
			state_set(gui.state);
			UIUtil.msg_show(this, getString(R.string.main_rec_started));
		}
	}

	private void rec_state_set(boolean active) {
		int r_color = (!active) ? R.color.control_button : R.color.recording;
		int color = getResources().getColor(r_color);
		if (!active && gui.main_color >= 0)
			color = 0xff000000 | gui.main_color;
		b.brec.setImageTintMode(PorterDuff.Mode.SRC_IN);
		b.brec.setImageTintList(ColorStateList.valueOf(color));

		brec_description_set(active);
	}

	private void brec_description_set(boolean active) {
		int r_desc = (active) ? R.string.brec_stop
			: (gui.playback_marker_show) ? R.string.brec_bookmark
			: (gui.record_mode == GUI.RECMODE_RADIO) ? R.string.brec_radio
			: R.string.brec;
		b.brec.setContentDescription(getString(r_desc));
	}

	private void rec_finished(int code, String filename) {
		state_set(gui.state);
		rec_state_set(false);

		String s = (code == 0) ? getString(R.string.main_rec_fin)
			: String.format(getString(R.string.main_rec_err), core.errstr(code));
		UIUtil.msg_show(this, s);

		if (gui.rec_ext_app) {
			gui.rec_ext_app = false;
			rec_ext_result((code == 0) ? filename : null);
		}
	}

	private void rec_ext_result(String file_name) {
		if (file_name == null) {
			setResult(RESULT_CANCELED);
			core.dbglog(TAG, "setResult RESULT_CANCELED");
			return;
		}

		Uri u = new PhiFileProvider().uri(this, file_name);
		Intent r = new Intent();
		r.setData(u);
		r.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		setResult(RESULT_OK, r);
		finish();
		core.dbglog(TAG, "setResult RESULT_OK %s", u.getPath());
	}

	private void rec_start_stop() {
		if (gui.state_test(GUI.STATE_RECORDING))
			track.record_stop(false);
		else
			rec_start();
	}

	private void rec_pause_toggle() {
		int r = track.record_pause_toggle(), res, st;
		if (r >= 0) {
			res = R.string.brec_paused;
			st = GUI.STATE_REC_PAUSED;
			if (r == 0) {
				res = R.string.brec_resumed;
				st = 0;
			}
			state(GUI.STATE_REC_PAUSED, st);
		} else {
			res = R.string.brec_start_longpress_hint;
		}
		gui.msg_show(this, getString(res));
	}

	private void rec_radio_start_stop() {
		if (gui.state_test(GUI.STATE_RECORDING)) {
			track.rec_radio_stop();
		} else {
			core.rec_radio_start();
			rec_state_set(true);
			state_set(gui.state);
			UIUtil.msg_show(this, getString(R.string.main_rec_started));
		}
	}

	private void rec_info_show() {
		if (!track.is_recording_mic()) {
			GUI.msg_show(this, "Not recording currently");
			return;
		}

		View v = LayoutInflater.from(this).inflate(R.layout.rec_info, null);
		TextView lInfo = v.findViewById(R.id.lInfo);
		rec_info_update(lInfo);
		Core.CoreTimer tmr = core.timer(1000, () -> {
				rec_info_update(lInfo);
			});

		Drawable d = getResources().getDrawable(R.drawable.ic_rec, getTheme());
		int color = getResources().getColor(R.color.control_button);
		if (gui.main_color >= 0)
			color = 0xff000000 | gui.main_color;
		d.setTintMode(PorterDuff.Mode.SRC_IN);
		d.setTintList(ColorStateList.valueOf(color));

		new AlertDialog.Builder(this)
			.setTitle("Recording")
			.setView(v)
			.setIcon(d)
			.setNegativeButton("Close", null)
			.setOnDismissListener((dialog) -> {
					core.timer_stop(tmr);
				})
			.show();
	}

	private void rec_info_update(TextView l) {
		if (!track.is_recording_mic())
			return;

		Phiola.RecInfo ri = track.rec_info();
		l.setText(String.format("%d:%02d\n"
			+ "%.2fdB / %.2fdB"
			, ri.sec / 60, ri.sec % 60
			, ri.cur_db, ri.max_db));
	}

	// FILE ACTIONS

	private void file_tags_show() { startActivity(new Intent(this, TagsActivity.class)); }
	private void file_tags_show_sel(int pos) {
		startActivity(new Intent(this, TagsActivity.class)
			.putExtra("pos", pos));
	}

	/** Delete file and update view */
	private void file_del(int how, int pos, String fn) {
		int res = R.string.fdelete_trash_moved;
		if (!core.setts.file_del) {
			String e = core.util.trash(core.setts.trash_dir, fn);
			if (!e.isEmpty()) {
				core.errlog(TAG, "Can't trash file %s: %s", fn, e);
				return;
			}
		} else {
			if (!core.file_delete(fn))
				return;
			res = R.string.fdelete_deleted;
		}
		gui.msg_show(this, getString(res));

		if (how == FD_ACTIVE)
			queue.active_remove(pos);
		else
			queue.current_remove(pos);
	}

	private void file_del_cur() {
		int pos = queue.active_pos();
		String fn = queue.active_track_url();
		if (fn != null)
			file_delete_ask(FD_ACTIVE, pos, fn);
	}

	private static final int
		FD_VISIBLE = 0,
		FD_ACTIVE = 1;

	private void file_delete_ask(int how, int pos, String fn) {
		int msg_id = R.string.fdelete_msg_trash;
		int ybtn_id = R.string.fdelete_btn_trash;
		if (core.setts.file_del) {
			msg_id = R.string.fdelete_msg_delete;
			ybtn_id = R.string.fdelete_btn_delete;
		}
		GUI.dlg_question(this, getString(R.string.fdelete_title)
			, String.format(getString(msg_id), fn)
			, getString(ybtn_id), getString(R.string.btn_cancel)
			, (dialog, which) -> file_del(how, pos, fn));
	}

	private void file_move(String fn, int pos) {
		gui.dlg_question(this, getString(R.string.fmove_title)
			, String.format(getString(R.string.fmove_msg), gui.cur_path)
			, getString(R.string.fmove_btn_confirm), getString(R.string.fmove_btn_cancel)
			, (dialog, which) -> { file_move_confirmed(fn, pos); }
			);
	}

	private void file_move_confirmed(String fn, int pos) {
		boolean r;
		if (fn == null)
			r = queue.active_track_move(pos, gui.cur_path);
		else
			r = queue.visible_track_move(pos, gui.cur_path);
		if (!r) {
			core.errlog(TAG, "file move: ERROR");
			return;
		}

		gui.msg_show(this, String.format(getString(R.string.fmove_done), gui.cur_path));
	}

	private void file_rename_ask(String fn, int pos) {
		gui.dlg_edit(this, getString(R.string.frename_title)
			, getString(R.string.frename_msg), Util.path_split3(fn)[1]
			, getString(R.string.frename_btn_confirm), getString(R.string.btn_cancel)
			, (new_text) -> { file_rename_confirmed(pos, new_text); }
			);
	}

	private void file_rename_confirmed(int pos, String name) {
		if (!queue.visible_track_rename(pos, name)) {
			core.errlog(TAG, "file rename: ERROR");
			return;
		}
		gui.msg_show(this, getString(R.string.frename_done));
	}

	// EXPLORER

	private void explorer_click() {
		list_leave();

		if (gui.view == GUI.V_PLAYLIST) {
			if (!user_ask_storage()) {
				core.errlog(TAG, "No permissions for accessing storage");
				b.bexplorer.setChecked(false);
				return;
			}
		}

		b.bexplorer.setChecked(true);
		b.bplaylist.setChecked(false);

		String name = null;
		if (gui.view == GUI.V_PLAYLIST) {
			gui.view = view_prev;
		} else if (gui.view == GUI.V_LIBRARY) {
			gui.view = GUI.V_EXPLORER;
			name = getString(R.string.bexplorer);
		} else {
			gui.view = GUI.V_LIBRARY;
			name = getString(R.string.blibrary);
		}

		if (name != null) {
			b.bexplorer.setText(name);
			b.bexplorer.setTextOn(name);
			b.bexplorer.setTextOff(name);
		}

		if (!gui.filter_hide)
			b.tfilter.setQuery("", false);

		if (gui.view == GUI.V_EXPLORER) {
			explorer.fill();
		} else {
			if (library.fill() != 0)
				UIUtil.msg_show(this, "Please set 'Music Library Directories' in Settings");
		}

		list_update();
		if (gui.view == GUI.V_LIBRARY)
			list_scroll(gui.mlib_scroll_pos);
		else
			list_scroll(gui.explorer_scroll_pos);
	}

	private static final int
		EC_ADD_PLAY = 0,
		EC_ADD_CUR = 1,
		EC_ADD_NEW = 2;

	private void explorer_cmd(int cmd, int i) {
		core.dbglog(TAG, "explorer_cmd() %d %d", cmd, i);
		Explorer.EventResult r = explorer.event((cmd != EC_ADD_PLAY), i);
		if (r.noop)
			return;

		if (r.filename == null) {
			b.list.setAdapter(pl_adapter);
			return;
		}

		explorer_event(r.filename, cmd);
	}

	private void library_cmd(int cmd, int pos) {
		String fn = library.file_name(pos);
		if (fn != null)
			explorer_event(fn, cmd);
	}

	private boolean is_playlist(String ext) {
		return ext.equalsIgnoreCase("m3u")
			|| ext.equalsIgnoreCase("m3u8");
	}

	private void explorer_event(String fn, int cmd) {
		int flags = Queue.ADD_RECURSE, n = -1;
		switch (cmd) {
		case EC_ADD_PLAY:
			flags = Queue.ADD;
			if (is_playlist(Util.path_split3(fn)[2])) {
				list_open_new(fn);
				return;
			}
			n = queue.current_items();
			break;

		case EC_ADD_CUR:
			break;

		case EC_ADD_NEW:
			list_new(Util.path_split3(fn)[1]);
		}

		queue.current_add(fn, flags);
		gui.msg_show(this, "Added %d items to playlist", 1);

		if (n >= 0)
			queue.current_play(n);
	}

	private void explorer_file_current_show() {
		String fn = track.cur_url();
		if (!fn.isEmpty())
			explorer_file_show(fn);
	}

	private void explorer_file_show(String fn) {
		gui.cur_path = new File(fn).getParent();
		if (gui.view != GUI.V_EXPLORER) {
			if (gui.view == GUI.V_PLAYLIST)
				gui.view = GUI.V_LIBRARY;
			explorer_click();
		} else {
			explorer.fill();
			list_update();
		}
		int pos = explorer.file_idx(fn);
		if (pos >= 0)
			b.list.scrollToPosition(pos);
	}

	// TRACKLIST

	private void plist_click() {
		b.bplaylist.setChecked(true);
		if (gui.view == GUI.V_PLAYLIST) {
			list_switch();
			return;
		}

		list_leave();
		b.bexplorer.setChecked(false);
		view_prev = gui.view;
		gui.view = GUI.V_PLAYLIST;
		if (!gui.filter_hide) {
			b.tfilter.setQuery(gui.list_filter, false);
			queue.current_filter(gui.list_filter);
		}

		list_update();
		list_show();
	}

	private String list_name(int i) {
		String s = gui.list_name(i);
		if (s.isEmpty())
			s = String.format(getString(R.string.main_playlist_n), i + 1);
		return s;
	}

	private void list_menu_show() {
		PopupMenu m = new PopupMenu(this, b.bplaylist);
		m.setOnMenuItemClickListener((item) -> {
				list_switch_i(item.getItemId());
				return true;
			});
		int n = queue.number();
		for (int i = 0;  i < n;  i++) {
			m.getMenu().add(0, i, 0, list_name(i));
		}
		m.show();
	}

	private void list_on_change(int how, int pos) {
		if (gui.view == GUI.V_PLAYLIST)
			pl_adapter.on_change(how, pos);
	}

	private void list_update() {
		pl_adapter.on_change(0, -1);
	}

	private void list_show() {
		list_scroll(gui.list_scroll_pos(queue.current_index()));
	}

	/** Called when we're leaving the current tab */
	private void list_leave() {
		LinearLayoutManager llm = (LinearLayoutManager)b.list.getLayoutManager();
		int pos = llm.findFirstCompletelyVisibleItemPosition();

		if (gui.view == GUI.V_PLAYLIST) {
			queue.current_filter("");
			gui.list_filter = b.tfilter.getQuery().toString();
			if (gui.list_filter.isEmpty())
				gui.list_scroll_pos_set(queue.current_index(), pos);
		} else if (gui.view == GUI.V_LIBRARY) {
			gui.mlib_scroll_pos = pos;
		} else if (gui.view == GUI.V_EXPLORER) {
			gui.explorer_scroll_pos = pos;
		}
	}

	private void list_filter_clear() {
		if (!b.tfilter.getQuery().toString().isEmpty()) {
			b.tfilter.setQuery("", false);
			list_filter("");
		}
	}

	private void list_filter(String filter) {
		core.dbglog(TAG, "list_filter: %s", filter);
		if (gui.view == GUI.V_PLAYLIST)
			queue.current_filter(filter);
		else if (gui.view == GUI.V_LIBRARY)
			library.filter(filter);
		else if (gui.view == GUI.V_EXPLORER)
			explorer.filter(filter);
		list_update();
	}

	private void bplaylist_text(int qi) {
		String s = list_name(qi);
		b.bplaylist.setText(s);
		b.bplaylist.setTextOn(s);
		b.bplaylist.setTextOff(s);
	}

	private void list_open_new(String fn) {
		list_new(Util.path_split3(fn)[1]);
		queue.current_add(fn, Queue.ADD);
		queue.current_play(0);
	}

	private void list_new(String name) {
		int qi = queue.new_list();
		if (qi < 0)
			return;
		gui.lists_number(qi + 1);

		gui.msg_show(this, String.format(getString(R.string.mlist_created), qi+1));
		queue.switch_list(qi);
		if (gui.view != GUI.V_PLAYLIST)
			plist_click();
		else
			list_update();

		if (name != null)
			gui.list_name_set(qi, name);

		bplaylist_text(qi);
	}

	private void list_close() {
		if (gui.view != GUI.V_PLAYLIST) return;

		if (0 == queue.current_items()) {
			list_close_confirmed();
			return;
		}

		gui.dlg_question(this, "Close playlist"
			, "Close the current playlist?"
			, "Close list", "Do nothing"
			, (dialog, which) -> { list_close_confirmed(); }
			);
	}

	private void list_close_confirmed() {
		int qi = queue.current_index();
		if (queue.current_close() != 0) {
			core.errlog(TAG, "Please wait until the conversion is complete");
			return;
		}

		gui.list_closed(qi);
		gui.msg_show(this, getString(R.string.mlist_closed));
		list_update();
		bplaylist_text(queue.current_index());
	}

	private void list_clear() {
		if (0 == queue.current_items())
			return;

		gui.dlg_question(this, "Clear playlist"
			, "Remove all items from the current playlist?"
			, "Clear", "Do nothing"
			, (dialog, which) -> { queue.current_clear(); }
			);
	}

	/** Remove currently playing track from playlist */
	private void list_rm() {
		int pos = queue.active_pos();
		if (pos < 0)
			return;

		list_filter_clear();
		queue.active_remove(pos);
		gui.msg_show(this, getString(R.string.mlist_trk_rm));
	}

	/** Show dialog for saving playlist file */
	private void list_save() {
		new ListSave().show(this, core, gui.list_name(queue.current_index()));
	}

	private void list_rename() {
		int pos = queue.current_index();
		gui.dlg_edit(this, "Rename List", "Specify the name for this list:", list_name(pos), "Rename", "Cancel", (s) -> {
				gui.list_name_set(pos, s);
				bplaylist_text(pos);
			});
	}

	private void list_add_show() {
		gui.dlg_edit(this, "Add To Playlist", "URL:", "", "Add", "Cancel", (s) -> {
				if (!core.track.supported_url(s)) {
					gui.msg_show(this, "Unsupported URL");
					return;
				}
				queue.current_add(s, 0);
			});
	}

	private void list_scroll(int n) {
		LinearLayoutManager llm = (LinearLayoutManager)b.list.getLayoutManager();
		llm.scrollToPositionWithOffset(n, 0);
	}

	private void list_switched(int i) {
		queue.current_filter(gui.list_filter);
		list_update();
		bplaylist_text(i);
		list_scroll(gui.list_scroll_pos(i));
	}

	private void list_switch() {
		list_leave();
		int qi = queue.switch_list_next();
		list_switched(qi);
	}

	private void list_switch_i(int i) {
		list_leave();
		queue.switch_list(i);
		list_switched(i);
	}

	private void list_next_add(String url) {
		int qi = queue.next_add(url);
		if (qi >= 0)
			gui.msg_show(this, String.format(getString(R.string.mlist_trk_added), qi+1));
	}

	private void list_files_move() {
		gui.dlg_question(this, "Move files"
			, String.format("Move all files in the current list to %s ?", gui.cur_path)
			, "Move All Files", "Do nothing"
			, (dialog, which) -> { list_files_move_confirmed(); }
			);
	}

	private void list_files_move_confirmed() {
		int n = queue.visible_move_all(gui.cur_path);
		String s = String.format("Moved %d files", n);
		if (n < 0)
			s = "Some files were NOT moved";
		gui.msg_show(this, s);
	}

	// CONVERSION

	static String q_error(int e) {
		switch (e) {
		case Queue.E_EXIST:
			return "Please close the existing Conversion list";
		case Queue.E_NOENT:
			return "Please navigate to a list you want to convert";
		}
		return "";
	}

	private void list_convert() {
		long qi_old = queue.current_id();
		int trk_pos = queue.active_pos();
		int qi = queue.convert_add(Queue.CONV_CUR_LIST);
		if (qi < 0) {

			if (qi == Queue.E_BUSY) {
				convert_busy();
				return;
			}

			core.errlog(TAG, q_error(qi));
			return;
		}

		gui.lists_number(qi + 1);
		gui.list_name_set(qi, "Conversion");

		startActivity(new Intent(this, ConvertActivity.class)
				.putExtra("current_list_id", qi_old)
				.putExtra("active_track_pos", trk_pos));
	}

	private void file_share(String url) {
		Uri u;
		try {
			u = new PhiFileProvider().uri(this, url);
		} catch (IllegalArgumentException e) {
			core.dbglog(TAG, "file_share: %s", e);
			UIUtil.msg_show(this, "Cannot share this file");
			return;
		}
		Intent i = new Intent(Intent.ACTION_SEND);
		i.setType("audio/*");
		i.putExtra(Intent.EXTRA_STREAM, u);
		i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		startActivity(Intent.createChooser(i, null));
	}

	private void file_convert() {
		long qi_old = queue.current_id();
		int trk_pos = queue.active_pos();
		int qi = queue.convert_add(Queue.CONV_CUR_FILE);
		if (qi < 0) {

			if (qi == Queue.E_BUSY) {
				convert_busy();
				return;
			}

			String e = q_error(qi);
			if (qi == Queue.E_NOENT)
				e = "Please start playback of the file you want to convert";
			core.errlog(TAG, e);
			return;
		}

		gui.lists_number(qi + 1);
		gui.list_name_set(qi, "Conversion");

		startActivity(new Intent(this, ConvertActivity.class)
				.putExtra("current_list_id", qi_old)
				.putExtra("active_track_pos", trk_pos)
				.putExtra("iname", track.cur_url())
				.putExtra("length", total_dur_msec));
	}

	/** Show dialog to trim the currently playing file */
	private void file_trim() {
		int qi = queue.convert_add(Queue.CONV_CUR_FILE);
		if (qi < 0) {
			if (qi == Queue.E_BUSY) {
				convert_busy();
				return;
			}

			String e = q_error(qi);
			if (qi == Queue.E_NOENT)
				e = "Please start playback first";
			UIUtil.msg_show(this, e);
			return;
		}

		gui.lists_number(qi + 1);
		gui.list_name_set(qi, "Conversion");
		gui.state_update(GUI.STATE_TRIMMING, GUI.STATE_TRIMMING);

		TrimDialog dlg = new TrimDialog();
		Bundle args = new Bundle();
		args.putString("iname", track.cur_url());
		args.putLong("length", total_dur_msec);
		dlg.setArguments(args);
		dlg.show(getSupportFragmentManager(), "trim");
	}

	/**
	Note: this notification may be received *after* EV_CONV_END event. */
	private void trim_finished(int code, String oname) {
		String e = "File trimmed";
		if (code != 0)
			e = String.format("Trim failed: %s", core.errstr(code));
		UIUtil.msg_show(this, e);
	}

	private void convert_busy() {
		gui.dlg_question(this, "Conversion in progress"
			, "Conversion is already in progress.\nDo you want to interrupt it?"
			, "Interrupt", "Do nothing"
			, (dialog, which) -> { convert_cancel(); }
			);
	}

	private void convert_cancel() {
		queue.convert_cancel();
		gui.msg_show(this, "Conversion has been interrupted");
	}

	// PLAYBACK

	private void play_pause_click() {
		if (track.state() == Track.STATE_PLAYING) {
			trackctl.pause();
		} else {
			trackctl.unpause();
		}
	}

	/** UI event from seek bar */
	private void seek(int percent) {
		trackctl.seek((total_dur_msec / 1000) * percent / 100 * 1000);
	}

	private void seek_back() {
		int percent = b.seekbar.getProgress() - core.play.play_seek_back_percent;
		seek((percent >= 0) ? percent : 0);
	}

	private void seek_fwd() {
		int percent = b.seekbar.getProgress() + core.play.play_seek_fwd_percent;
		seek((percent < 100) ? percent : 99);
	}

	private void playback_marker_set() {
		int sec = (int)(core.track.curpos_msec() / 1000);
		gui.playback_marker_pos_sec = sec;
		gui.msg_show(this, getString(R.string.bbmark_set), sec / 60, sec % 60);
	}

	private void playback_marker_jump() {
		if (gui.playback_marker_pos_sec < 0) {
			gui.msg_show(this, getString(R.string.bbmark_set_hint));
			return;
		}
		trackctl.seek((long)gui.playback_marker_pos_sec * 1000);
	}

	/** Toggle playback auto-stop timer */
	private void play_auto_stop() {
		String s;
		int value_min = queue.auto_stop_toggle();
		if (value_min > 0) {
			state(GUI.STATE_AUTO_STOP, GUI.STATE_AUTO_STOP);
			s = String.format(getString(R.string.mplay_auto_stop_msg), value_min);
		} else {
			state(GUI.STATE_AUTO_STOP, 0);
			s = "Disabled auto-stop timer";
		}
		gui.msg_show(this, s);
	}

	/** Called by Track when a new track is initialized */
	private void track_opening(TrackHandle t) {
		String title = t.name;
		if (!t.pmeta.date.isEmpty())
			title = String.format("%s [%s]", title, t.pmeta.date);
		if (gui.ainfo_in_title && !t.pmeta.info.isEmpty())
			title = String.format("%s [%s]", title, t.pmeta.info);
		b.lname.setText(title);

		b.seekbar.setProgress(0);
		if (t.state == Track.STATE_PAUSED) {
			state(GUI.MASK_PLAYBACK, GUI.STATE_PAUSED);
		} else {
			state(GUI.MASK_PLAYBACK, GUI.STATE_PLAYING);
		}
	}

	/** Called by Track after a track is finished */
	private void track_closing(TrackHandle t) {
		b.lname.setText("");
		b.lpos.setText("");
		b.seekbar.setProgress(0);
	}

	private void track_closed(TrackHandle t) {
		int st = GUI.STATE_DEF;
		if (queue.auto_stop_active)
			st |= GUI.STATE_AUTO_STOP;
		state(GUI.MASK_PLAYBACK | GUI.STATE_AUTO_STOP, st);
	}

	/** Called by Track during playback */
	private void track_update(TrackHandle t) {
		core.dbglog(TAG, "track_update: state:%d pos:%d", t.state, t.pos_msec);
		switch (t.state) {
		case Track.STATE_PAUSED:
			state(GUI.MASK_PLAYBACK, GUI.STATE_PAUSED);
			break;

		case Track.STATE_PLAYING:
			state(GUI.MASK_PLAYBACK, GUI.STATE_PLAYING);
			break;
		}

		String s;
		int progress = 0;
		long pos = t.pos_msec / 1000;
		long pos_min = pos / 60;
		int pos_sec = (int)(pos % 60);
		total_dur_msec = t.pmeta.length_msec;

		if (t.pmeta.length_msec == 0) {
			s = String.format("%d:%02d / --"
				, pos_min, pos_sec);

		} else {
			long dur = t.pmeta.length_msec / 1000;
			if (dur != 0)
				progress = (int)(pos * 100 / dur);

			s = String.format("%d:%02d / %d:%02d"
				, pos_min, pos_sec, dur / 60, dur % 60);
		}

		b.seekbar.setProgress(progress);
		b.lpos.setText(s);
	}
}
