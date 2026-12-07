package com.shijie.tv.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.shijie.tv.R;
import com.shijie.tv.model.SourceRecord;

import java.util.List;

public class SourceAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<SourceRecord> items;

    public SourceAdapter(Context context, List<SourceRecord> items) {
        this.inflater = LayoutInflater.from(context);
        this.items = items;
    }
    public int getCount() { return items.size(); }
    public SourceRecord getItem(int position) { return items.get(position); }
    public long getItemId(int position) { return position; }

    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_source, parent, false);
            holder = new Holder();
            holder.dot = (TextView) convertView.findViewById(R.id.source_dot);
            holder.name = (TextView) convertView.findViewById(R.id.source_name);
            holder.url = (TextView) convertView.findViewById(R.id.source_url);
            holder.state = (TextView) convertView.findViewById(R.id.source_state);
            convertView.setTag(holder);
        } else holder = (Holder) convertView.getTag();
        SourceRecord record = getItem(position);
        holder.name.setText(record.name + (record.active ? " · 当前" : ""));
        holder.url.setText(record.url);
        holder.state.setText(record.state);
        int color = "内容可用".equals(record.state) ? R.color.success : R.color.warning;
        holder.dot.setTextColor(parent.getResources().getColor(color));
        holder.state.setTextColor(parent.getResources().getColor(color));
        return convertView;
    }

    private static class Holder { TextView dot, name, url, state; }
}
