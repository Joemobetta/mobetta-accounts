package com.joemobetta.accounts;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The app list. Each row shows the app, its two open buttons, and the Work toggle. */
public final class AppListAdapter extends BaseAdapter {

    public interface Listener {
        void onToggle(AppEntry app, boolean addToWork);
        void onOpenPersonal(AppEntry app);
        void onOpenWork(AppEntry app);
    }

    private final LayoutInflater inflater;
    private final Listener listener;
    private final int colorInWork;
    private final int colorPersonalOnly;
    private List<AppEntry> items = new ArrayList<>();
    private Set<String> workPackages = new HashSet<>();

    public AppListAdapter(Context context, Listener listener) {
        this.inflater = LayoutInflater.from(context);
        this.listener = listener;
        this.colorInWork = context.getColor(R.color.green);
        this.colorPersonalOnly = context.getColor(R.color.text_muted);
    }

    public void setItems(List<AppEntry> newItems, Set<String> newWorkPackages) {
        items = new ArrayList<>(newItems);
        workPackages = new HashSet<>(newWorkPackages);
        notifyDataSetChanged();
    }

    public boolean isInWork(String packageName) {
        return workPackages.contains(packageName);
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public AppEntry getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_app, parent, false);
            holder = new Holder(convertView);
            convertView.setTag(holder);
        } else {
            holder = (Holder) convertView.getTag();
        }

        final AppEntry app = getItem(position);
        final boolean inWork = workPackages.contains(app.packageName);

        holder.icon.setImageDrawable(app.icon);
        holder.name.setText(app.label);
        holder.subtitle.setText(inWork ? "Personal + Work" : "Personal only");
        holder.subtitle.setTextColor(inWork ? colorInWork : colorPersonalOnly);

        holder.switchWork.setOnCheckedChangeListener(null);
        holder.switchWork.setChecked(inWork);
        holder.switchWork.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked != inWork) {
                listener.onToggle(app, isChecked);
            }
        });

        holder.openPersonal.setOnClickListener(v -> listener.onOpenPersonal(app));
        holder.openWork.setEnabled(inWork);
        holder.openWork.setAlpha(inWork ? 1f : 0.45f);
        holder.openWork.setOnClickListener(inWork ? v -> listener.onOpenWork(app) : null);

        return convertView;
    }

    private static final class Holder {
        final ImageView icon;
        final TextView name;
        final TextView subtitle;
        final Switch switchWork;
        final Button openPersonal;
        final Button openWork;

        Holder(View view) {
            icon = view.findViewById(R.id.appIcon);
            name = view.findViewById(R.id.appName);
            subtitle = view.findViewById(R.id.appSubtitle);
            switchWork = view.findViewById(R.id.workSwitch);
            openPersonal = view.findViewById(R.id.openPersonal);
            openWork = view.findViewById(R.id.openWork);
        }
    }
}
