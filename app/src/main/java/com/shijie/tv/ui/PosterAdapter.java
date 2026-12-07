package com.shijie.tv.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;

import com.shijie.tv.R;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.net.ImageLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

public class PosterAdapter extends BaseAdapter {
    public interface OnPosterClickListener { void onPosterClick(MediaEntry item); }
    private final LayoutInflater inflater;
    private final List<MediaEntry> items = new ArrayList<MediaEntry>();
    private final OnPosterClickListener listener;
    private final boolean showSource;
    private final int itemLayout;
    private final Set<String> selectedKeys = new HashSet<String>();
    private boolean selectionMode;

    public PosterAdapter(Context context, OnPosterClickListener listener) {
        this(context, listener, false);
    }

    public PosterAdapter(Context context, OnPosterClickListener listener, boolean showSource) {
        this(context, listener, showSource, R.layout.item_poster);
    }

    public PosterAdapter(Context context, OnPosterClickListener listener, boolean showSource, int itemLayout) {
        inflater = LayoutInflater.from(context);
        this.listener = listener;
        this.showSource = showSource;
        this.itemLayout = itemLayout;
    }
    public int getCount() { return items.size(); }
    public MediaEntry getItem(int position) { return items.get(position); }
    public long getItemId(int position) { return position; }

    public void setItems(List<MediaEntry> values) {
        items.clear();
        if (values != null) items.addAll(values);
        notifyDataSetChanged();
    }

    public void appendItems(List<MediaEntry> values) {
        if (values == null || values.isEmpty()) return;
        items.addAll(values);
        notifyDataSetChanged();
    }

    public void setSelection(boolean enabled, Set<String> keys) {
        selectionMode = enabled;
        selectedKeys.clear();
        if (keys != null) selectedKeys.addAll(keys);
        notifyDataSetChanged();
    }

    public static String itemKey(MediaEntry item) {
        return item.sourceId + "\n" + item.siteKey + "\n" + item.id;
    }

    public void attachTo(GridView grid) {
        grid.setAdapter(this);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (listener != null && position >= 0 && position < items.size()) {
                    listener.onPosterClick(getItem(position));
                }
            }
        });
    }

    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = inflater.inflate(itemLayout, parent, false);
            holder = new Holder();
            holder.image = (ImageView) convertView.findViewById(R.id.poster_image);
            holder.title = (TextView) convertView.findViewById(R.id.poster_title);
            holder.subtitle = (TextView) convertView.findViewById(R.id.poster_subtitle);
            holder.source = (TextView) convertView.findViewById(R.id.poster_source);
            holder.note = (TextView) convertView.findViewById(R.id.poster_note);
            holder.selection = (TextView) convertView.findViewById(R.id.poster_selection);
            convertView.setTag(holder);
        } else holder = (Holder) convertView.getTag();
        convertView.setFocusable(false);
        convertView.setClickable(false);
        MediaEntry item = getItem(position);
        holder.title.setText(item.name);
        holder.image.setContentDescription(item.name);
        holder.subtitle.setText(item.subtitle());
        String source = item.sourceLabel();
        holder.source.setText(source);
        holder.source.setVisibility(showSource && source.length() > 0 ? View.VISIBLE : View.GONE);
        holder.note.setText(item.remarks);
        holder.note.setVisibility(item.remarks.length() == 0 ? View.GONE : View.VISIBLE);
        holder.selection.setVisibility(selectionMode && selectedKeys.contains(itemKey(item))
                ? View.VISIBLE : View.GONE);
        ImageLoader.load(holder.image, item.pic);
        return convertView;
    }

    private static class Holder { ImageView image; TextView title; TextView subtitle; TextView source; TextView note; TextView selection; }
}
