package android.widget;

import android.view.View;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: SpinnerAdapter interface. */
public interface SpinnerAdapter {
    int getCount();
    Object getItem(int position);
    long getItemId(int position);
    View getView(int position, View convertView, ViewGroup parent);
    View getDropDownView(int position, View convertView, ViewGroup parent);
}
