package com.shijie.tv.ui;

import android.app.Fragment;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.SkinTemplatePreferences;

public class SkinTemplateFragment extends Fragment {
    private String selectedTemplate;
    private TextView currentValue;
    private LinearLayout templateRow;

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.fragment_skin_templates, container, false);
        selectedTemplate = SkinTemplatePreferences.get(getActivity());
        currentValue = (TextView) root.findViewById(R.id.skin_template_current);
        templateRow = (LinearLayout) root.findViewById(R.id.skin_template_row);
        currentValue.setText("当前使用  ·  " + SkinTemplatePreferences.label(selectedTemplate));
        root.findViewById(R.id.skin_template_back).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { goBack(); }
        });
        populateTemplates(inflater);
        return root;
    }

    private void populateTemplates(LayoutInflater inflater) {
        String[] templates = new String[]{
                SkinTemplatePreferences.CINEMA,
                SkinTemplatePreferences.EDITORIAL,
                SkinTemplatePreferences.LIVE
        };
        for (final String template : templates) {
            View card = inflater.inflate(R.layout.item_skin_template, templateRow, false);
            SkinTemplatePreviewView preview = (SkinTemplatePreviewView) card.findViewById(R.id.skin_template_preview);
            TextView name = (TextView) card.findViewById(R.id.skin_template_name);
            TextView description = (TextView) card.findViewById(R.id.skin_template_description);
            TextView badge = (TextView) card.findViewById(R.id.skin_template_badge);
            preview.setTemplate(template);
            card.setTag(template);
            name.setText(SkinTemplatePreferences.label(template));
            description.setText(SkinTemplatePreferences.description(template));
            card.setSelected(template.equals(selectedTemplate));
            badge.setVisibility(template.equals(selectedTemplate) ? View.VISIBLE : View.INVISIBLE);
            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { selectTemplate(template); }
            });
            templateRow.addView(card);
        }
        templateRow.getChildAt(0).post(new Runnable() {
            public void run() {
                for (int i = 0; i < templateRow.getChildCount(); i++) {
                    View child = templateRow.getChildAt(i);
                    if (child.isSelected()) {
                        child.requestFocus();
                        return;
                    }
                }
                templateRow.getChildAt(0).requestFocus();
            }
        });
    }

    private void selectTemplate(String template) {
        selectedTemplate = template;
        SkinTemplatePreferences.set(getActivity(), template);
        final MainActivity activity = (MainActivity) getActivity();
        activity.applySkinTemplate(template);
        // Recreate the home screen immediately so the selected layout is visible.
        activity.getWindow().getDecorView().post(new Runnable() {
            public void run() { if (!activity.isFinishing()) activity.showHome(); }
        });
        currentValue.setText("当前使用  ·  " + SkinTemplatePreferences.label(template));
        for (int i = 0; i < templateRow.getChildCount(); i++) {
            View child = templateRow.getChildAt(i);
            String id = (String) child.getTag();
            boolean selected = template.equals(id);
            child.setSelected(selected);
            TextView badge = (TextView) child.findViewById(R.id.skin_template_badge);
            badge.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        }
        Toast.makeText(getActivity(), "已切换至" + SkinTemplatePreferences.label(template), Toast.LENGTH_SHORT).show();
    }

    private void goBack() {
        if (getFragmentManager().getBackStackEntryCount() > 0) {
            getFragmentManager().popBackStack();
            final MainActivity activity = (MainActivity) getActivity();
            activity.findViewById(R.id.content_container).post(new Runnable() {
                public void run() { activity.applySkinTemplate(SkinTemplatePreferences.get(activity)); }
            });
        } else {
            ((MainActivity) getActivity()).showSettings();
        }
    }
}
