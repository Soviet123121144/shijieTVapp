package com.shijie.tv.ui;

import android.app.Fragment;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.shijie.tv.R;

public class MessageFragment extends Fragment {
    public static MessageFragment newInstance(String title, String body) {
        MessageFragment fragment = new MessageFragment();
        Bundle args = new Bundle();
        args.putString("title", title);
        args.putString("body", body);
        fragment.setArguments(args);
        return fragment;
    }

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View view = inflater.inflate(R.layout.fragment_message, container, false);
        ((TextView) view.findViewById(R.id.message_title)).setText(getArguments().getString("title"));
        ((TextView) view.findViewById(R.id.message_body)).setText(getArguments().getString("body"));
        return view;
    }
}

