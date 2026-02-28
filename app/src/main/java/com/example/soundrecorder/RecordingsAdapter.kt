package com.example.soundrecorder

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.CheckBox
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.soundapp.R // Import the R class from the main app package

class RecordingsAdapter(private var recordings: List<String>) :
    RecyclerView.Adapter<RecordingsAdapter.ViewHolder>() {

    var currentlyPlayingFile: String? = null
    private val selectedItems = mutableSetOf<String>()

    // Interface for click listeners
    interface OnItemClickListener {
        fun onItemClick(fileName: String)
        fun onDeleteClick(fileName: String)
        // Optional: callback for selection change
        fun onSelectionChanged(selectedCount: Int)
    }
    private var listener: OnItemClickListener? = null

    fun setOnItemClickListener(listener: OnItemClickListener) {
        this.listener = listener
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.list_item_recording, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val recordingName = recordings[position]
        holder.recordingNameTextView.text = recordingName
        holder.selectCheckBox.isChecked = selectedItems.contains(recordingName)

        if (recordingName == currentlyPlayingFile) {
            holder.itemView.setBackgroundColor(ContextCompat.getColor(holder.itemView.context, R.color.purple_200_alpha)) // Example highlight
        } else {
            holder.itemView.setBackgroundColor(ContextCompat.getColor(holder.itemView.context, android.R.color.transparent))
        }

        holder.itemView.setOnClickListener {
            // Toggle selection on item click if needed, or handle play
            listener?.onItemClick(recordingName)
        }

        holder.selectCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                selectedItems.add(recordingName)
            } else {
                selectedItems.remove(recordingName)
            }
            listener?.onSelectionChanged(selectedItems.size)
        }

        holder.deleteButton.setOnClickListener {
            listener?.onDeleteClick(recordingName)
            // Also remove from selection if deleted
            if (selectedItems.remove(recordingName)) {
                listener?.onSelectionChanged(selectedItems.size)
            }
        }
    }

    override fun getItemCount(): Int {
        return recordings.size
    }

    fun updateData(newRecordings: List<String>) {
        this.recordings = newRecordings
        // Clear selection when data is updated, or handle more gracefully
        selectedItems.clear()
        listener?.onSelectionChanged(0)
        notifyDataSetChanged() // Consider using DiffUtil for better performance later
    }

    fun setCurrentlyPlaying(fileName: String?) {
        val previousPlayingFile = currentlyPlayingFile
        currentlyPlayingFile = fileName
        // Refresh previous and new playing items for visual update
        previousPlayingFile?.let { val index = recordings.indexOf(it); if (index != -1) notifyItemChanged(index) }
        currentlyPlayingFile?.let { val index = recordings.indexOf(it); if (index != -1) notifyItemChanged(index) }
    }

    fun getSelectedItems(): List<String> {
        return selectedItems.toList()
    }

    fun clearSelection() {
        selectedItems.clear()
        notifyDataSetChanged() // Redraw all items to clear checkboxes
        listener?.onSelectionChanged(0)
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val recordingNameTextView: TextView = itemView.findViewById(R.id.textViewRecordingName)
        val deleteButton: ImageButton = itemView.findViewById(R.id.buttonDeleteRecording)
        val selectCheckBox: CheckBox = itemView.findViewById(R.id.checkboxSelectItem)
    }
}