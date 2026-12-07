package com.shijie.tv.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.shijie.tv.R;
import com.shijie.tv.model.LiveSourceRecord;

import java.util.List;

public class LiveSourceAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<LiveSourceRecord> items;

    public LiveSourceAdapter(Context context, List<LiveSourceRecord> items) {
        inflater = LayoutInflater.from(context);
        this.items = items;
    }

    public int getCount() { return items.size(); }
    public LiveSourceRecord getItem(int position) { return items.get(position); }
    public long getItemId(int position) { return position; }

    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_source, parent, false);
            holder = new Holder();
            holder.dot = (TextView) convertView.findViewById(R.id.source_dot);
            holder.name = (TextView) convertView.findViewById(R.id.source_name);
            holder.url = (TextView) convertView.findViewById(R.id.source_url);
            holder.type = (TextView) convertView.findViewById(R.id.source_type);
            holder.state = (TextView) convertView.findViewById(R.id.source_state);
            convertView.setTag(holder);
        } else holder = (Holder) convertView.getTag();
        LiveSourceRecord record = getItem(position);
        holder.name.setText(record.name);
        holder.url.setText(record.url);
        holder.type.setText("直播源");
        holder.state.setText(record.active ? "当前启用" : "备用");
        int color = record.active ? R.color.success : R.color.text_quiet;
        holder.dot.setTextColor(parent.getResources().getColor(color));
        holder.state.setTextColor(parent.getResources().getColor(color));
        return convertView;
    }

    private static final class Holder { TextView dot, name, url, type, state; }
}
