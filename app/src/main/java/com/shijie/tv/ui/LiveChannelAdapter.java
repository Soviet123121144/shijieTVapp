package com.shijie.tv.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.shijie.tv.R;
import com.shijie.tv.model.LiveChannel;

import java.util.ArrayList;
import java.util.List;

public class LiveChannelAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<LiveChannel> channels = new ArrayList<LiveChannel>();

    public LiveChannelAdapter(Context context) { inflater = LayoutInflater.from(context); }

    public void setChannels(List<LiveChannel> values) {
        channels.clear();
        if (values != null) channels.addAll(values);
        notifyDataSetChanged();
    }

    public int getCount() { return channels.size(); }
    public LiveChannel getItem(int position) { return channels.get(position); }
    public long getItemId(int position) { return position; }

    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_live_channel, parent, false);
            holder = new ViewHolder();
            holder.name = (TextView) convertView.findViewById(R.id.live_channel_name);
            holder.meta = (TextView) convertView.findViewById(R.id.live_channel_meta);
            convertView.setTag(holder);
        } else holder = (ViewHolder) convertView.getTag();
        LiveChannel channel = getItem(position);
        holder.name.setText(channel.name);
        holder.meta.setText(channel.group + " · 直播");
        return convertView;
    }

    private static final class ViewHolder {
        TextView name;
        TextView meta;
    }
}
