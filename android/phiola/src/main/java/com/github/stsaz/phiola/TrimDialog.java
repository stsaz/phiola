/** phiola/Android: in-place trim dialog
2026, Simon Zolin */

package com.github.stsaz.phiola;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;

import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;

import java.util.Arrays;

import com.github.stsaz.phiola.databinding.DialogTrimBinding;

public class TrimDialog extends DialogFragment {
	private Core core;
	private DialogTrimBinding b;
	private AlertDialog dlg;
	private Button b_trim;
	private String iname;
	private long length_msec;

	@NonNull
	@Override
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		iname = requireArguments().getString("iname");
		length_msec = requireArguments().getLong("length", 0);

		b = DialogTrimBinding.inflate(getLayoutInflater());
		init();
		core = Core.getInstance();

		dlg = new AlertDialog.Builder(requireContext())
			.setTitle(R.string.trim_title)
			.setView(b.getRoot())
			.setNegativeButton(android.R.string.cancel, (d, w) -> done(-1))
			.setPositiveButton(R.string.trim_btn, null)
			.create();
		dlg.setOnShowListener((d) -> {
			b_trim = dlg.getButton(DialogInterface.BUTTON_POSITIVE);
			b_trim.setEnabled(b.cbOverwrite.isChecked());
			b_trim.setOnClickListener((v) -> trim());
		});
		return dlg;
	}

	@Override
	public void onCancel(DialogInterface d) {
		done(-1);
	}

	@Override
	public void onDestroy() {
		core.unref();
		super.onDestroy();
	}

	private void init() {
		b.lFile.setText(Util.path_split2(iname)[1]);

		SeekBar.OnSeekBarChangeListener sbcl = new SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
				if (fromUser) {
					if (seekBar.getId() == R.id.sbFrom)
						b.eFrom.setText(time_str(time_value(progress)));
					else
						b.eUntil.setText((progress > 0 && progress < 100) ? time_str(time_value(progress)) : "");
				}
			}
			@Override
			public void onStartTrackingTouch(SeekBar seekBar) {}
			@Override
			public void onStopTrackingTouch(SeekBar seekBar) {}
		};
		b.sbFrom.setOnSeekBarChangeListener(sbcl);
		b.sbUntil.setOnSeekBarChangeListener(sbcl);

		b.eFrom.setOnFocusChangeListener((v, has) -> { if (!has) pos_sync(b.eFrom, b.sbFrom, 0); });
		b.eUntil.setOnFocusChangeListener((v, has) -> { if (!has) pos_sync(b.eUntil, b.sbUntil, 100); });

		b.bFromSetCur.setOnClickListener((v) -> pos_set_cur(true));
		b.bUntilSetCur.setOnClickListener((v) -> pos_set_cur(false));

		b.cbOverwrite.setOnCheckedChangeListener((v, checked) -> {
			if (b_trim != null)
				b_trim.setEnabled(checked);
		});
	}

	private void pos_sync(EditText e, SeekBar sb, int def) {
		long msec = UtilNative.timeValue(e.getText().toString());
		sb.setProgress((msec >= 0) ? time_progress(msec) : def);
	}

	private int time_progress(long msec) {
		return (length_msec != 0) ? (int)(msec * 100 / length_msec) : 0;
	}
	private long time_value(int progress) {
		return length_msec * progress / 100;
	}
	private String time_str(long msec) {
		return String.format("%d:%02d", msec / 60000, (msec / 1000) % 60);
	}

	/** Set 'from/until' position equal to the current playing position */
	private void pos_set_cur(boolean from) {
		long msec = core.track.curpos_msec();
		String s = time_str(msec);
		if (from) {
			b.sbFrom.setProgress(time_progress(msec));
			b.eFrom.setText(s);
		} else {
			b.sbUntil.setProgress(time_progress(msec));
			b.eUntil.setText(s);
		}
	}

	private static boolean can_copy(String name) {
		String ext = Util.path_split3(name)[2].toLowerCase();
		return ext.equals("aac")
			|| ext.equals("m4a")
			|| ext.equals("mp3")
			|| ext.equals("ogg") || ext.equals("opus");
	}

	private void trim() {
		String from = b.eFrom.getText().toString();
		String until = b.eUntil.getText().toString();

		long from_msec = UtilNative.timeValue(from);
		long until_msec = UtilNative.timeValue(until);
		if (from_msec >= 0 && until_msec >= 0 && until_msec <= from_msec) {
			b.lStatus.setText(R.string.trim_bad_range);
			return;
		}

		Phiola.ConvertParams p = new Phiola.ConvertParams();
		p.out_name = iname; // in-place
		p.from_msec = from;
		p.to_msec = until;
		p.flags = Phiola.ConvertParams.COF_OVERWRITE;
		p.flags |= (can_copy(iname)) ? Phiola.ConvertParams.COF_COPY : 0;

		String r = core.queue().convert_begin(p);
		if (r != null) {
			b.lStatus.setText(r);
			return;
		}

		dismiss();
	}

	private void done(int code) {
		core.event(Core.EV_TRIM_DISMISS);
		dismiss();
	}
}
