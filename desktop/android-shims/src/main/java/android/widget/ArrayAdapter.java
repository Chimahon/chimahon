package android.widget;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: ArrayAdapter. */
public class ArrayAdapter<T> implements SpinnerAdapter, Filterable {
    private final Context context;
    private final int resource;
    private final List<T> objects;

    public ArrayAdapter(Context context, int resource) {
        this(context, resource, new ArrayList<>());
    }

    public ArrayAdapter(Context context, int resource, List<T> objects) {
        this.context = context;
        this.resource = resource;
        this.objects = objects != null ? new ArrayList<>(objects) : new ArrayList<>();
    }

    public ArrayAdapter(Context context, int resource, T[] objects) {
        this.context = context;
        this.resource = resource;
        this.objects = new ArrayList<>();
        if (objects != null) {
            for (T o : objects) this.objects.add(o);
        }
    }

    public Context getContext() { return context; }

    @Override public int getCount() { return objects.size(); }
    @Override public T getItem(int position) { return objects.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        TextView tv = convertView instanceof TextView ? (TextView) convertView : new TextView(context);
        T item = getItem(position);
        tv.setText(item != null ? item.toString() : "");
        return tv;
    }

    @Override
    public View getDropDownView(int position, View convertView, ViewGroup parent) {
        return getView(position, convertView, parent);
    }

    public void clear() { objects.clear(); }
    public void add(T object) { objects.add(object); }
    public void addAll(java.util.Collection<? extends T> collection) { if (collection != null) objects.addAll(collection); }
    public void notifyDataSetChanged() { }
    public void notifyDataSetInvalidated() { }
    public void setDropDownViewResource(int resource) { }

    @Override
    public Filter getFilter() { return null; }
}
