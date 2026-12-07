package com.shijie.tv.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;

import com.shijie.tv.R;
import com.shijie.tv.model.LiveGroup;

import java.util.ArrayList;
import java.util.List;

public class LiveGroupAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<LiveGroup> groups = new ArrayList<LiveGroup>();
    private int selectedIndex;

    public LiveGroupAdapter(Context context) { inflater = LayoutInflater.from(context); }

    public void setGroups(List<LiveGroup> values) {
        groups.clear();
        if (values != null) groups.addAll(values);
        selectedIndex = 0;
        notifyDataSetChanged();
    }

    public void setSelectedIndex(int value) {
        selectedIndex = value;
        notifyDataSetChanged();
    }

    public int getCount() { return groups.size(); }
    public LiveGroup getItem(int position) { return groups.get(position); }
    public long getItemId(int position) { return position; }

    public View getView(int position, View convertView, ViewGroup parent) {
        Button button = convertView instanceof Button
                ? (Button) convertView
                : (Button) inflater.inflate(R.layout.item_live_group, parent, false);
        LiveGroup group = getItem(position);
        button.setText(group.name + "  " + group.channels.size());
        button.setSelected(position == selectedIndex);
        return button;
    }
}
