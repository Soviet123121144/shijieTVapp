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

public class SourcePickerAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<SourceRecord> items;

    public SourcePickerAdapter(Context context, List<SourceRecord> items) {
        inflater = LayoutInflater.from(context);
        this.items = items;
    }

    public int getCount() { return items.size(); }
    public SourceRecord getItem(int position) { return items.get(position); }
    public long getItemId(int position) { return position; }

    public View getView(int position, View convertView, ViewGroup parent) {
        TextView view = convertView == null
                ? (TextView) inflater.inflate(R.layout.item_source_picker, parent, false)
                : (TextView) convertView;
        SourceRecord record = getItem(position);
        view.setText(record.name == null || record.name.length() == 0 ? "未命名源" : record.name);
        view.setSelected(record.active);
        view.setContentDescription(record.name);
        return view;
    }
}
