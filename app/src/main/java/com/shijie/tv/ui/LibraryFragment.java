package com.shijie.tv.ui;

import android.app.AlertDialog;
import android.app.Fragment;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.LibraryDatabase;
import com.shijie.tv.data.SkinTemplatePreferences;
import com.shijie.tv.model.MediaEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public class LibraryFragment extends Fragment {
    private final ArrayList<MediaEntry> items = new ArrayList<MediaEntry>();
    private final Set<String> selected = new HashSet<String>();
    private PosterAdapter adapter;
    private Button selectButton;
    private Button deleteButton;
    private Button cancelButton;
    private TextView count;
    private String kind;
    private boolean selectionMode;

    public static LibraryFragment newInstance(String kind, String title) {
        LibraryFragment fragment = new LibraryFragment();
        Bundle args = new Bundle();
        args.putString("kind", kind);
        args.putString("title", title);
        fragment.setArguments(args);
        return fragment;
    }

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.fragment_library, container, false);
        kind = getArguments().getString("kind");
        ((TextView) root.findViewById(R.id.library_title)).setText(getArguments().getString("title"));
        count = (TextView) root.findViewById(R.id.library_count);
        selectButton = (Button) root.findViewById(R.id.library_select);
        deleteButton = (Button) root.findViewById(R.id.library_delete);
        cancelButton = (Button) root.findViewById(R.id.library_cancel);
        final boolean canDelete = "history".equals(kind);
        selectButton.setVisibility(canDelete ? View.VISIBLE : View.GONE);
        adapter = new PosterAdapter(getActivity(), new PosterAdapter.OnPosterClickListener() {
            public void onPosterClick(MediaEntry item) {
                if (selectionMode) toggleSelection(item);
                else ((MainActivity) getActivity()).showDetail(item);
            }
        }, true, R.layout.item_library_row);
        reload();
        AdapterView<?> grid = (AdapterView<?>) root.findViewById(R.id.library_grid);
        adapter.attachTo(grid);
        grid.setEmptyView(root.findViewById(R.id.library_empty));
        selectButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { setSelectionMode(true); }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { setSelectionMode(false); }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { confirmDelete(); }
        });
        return root;
    }

    private void reload() {
        items.clear();
        items.addAll(LibraryDatabase.get(getActivity()).list(kind));
        if (adapter != null) {
            adapter.setItems(items);
            SkinTheme.apply(getActivity(), SkinTemplatePreferences.get(getActivity()));
        }
        if (count != null) count.setText(items.size() + " 项");
    }

    private void setSelectionMode(boolean enabled) {
        selectionMode = enabled;
        if (!enabled) selected.clear();
        selectButton.setVisibility(enabled ? View.GONE : View.VISIBLE);
        deleteButton.setVisibility(enabled ? View.VISIBLE : View.GONE);
        cancelButton.setVisibility(enabled ? View.VISIBLE : View.GONE);
        updateSelectionUi();
        (enabled ? cancelButton : selectButton).requestFocus();
    }

    private void toggleSelection(MediaEntry item) {
        String key = PosterAdapter.itemKey(item);
        if (!selected.add(key)) selected.remove(key);
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        adapter.setSelection(selectionMode, selected);
        deleteButton.setText(selected.isEmpty() ? "删除所选" : "删除所选（" + selected.size() + "）");
        deleteButton.setEnabled(!selected.isEmpty());
    }

    private void confirmDelete() {
        if (selected.isEmpty()) return;
        new AlertDialog.Builder(getActivity())
                .setTitle("删除播放记录")
                .setMessage("确定删除已选择的 " + selected.size() + " 部影片记录？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        ArrayList<MediaEntry> removing = new ArrayList<MediaEntry>();
                        for (MediaEntry item : items) {
                            if (selected.contains(PosterAdapter.itemKey(item))) removing.add(item);
                        }
                        int removed = LibraryDatabase.get(getActivity()).remove(removing, kind);
                        setSelectionMode(false);
                        reload();
                        Toast.makeText(getActivity(), "已删除 " + removed + " 条播放记录", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }
}
