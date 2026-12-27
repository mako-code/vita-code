package dev.mako.vita.code.data

import dev.mako.vita.code.core.R

// The sentences for the server's own tools. A sentence that several tools share is there once.

internal class CountedCalls(val counted: Int, val once: Int? = null)

private fun pick(status: String, running: Int, completed: Int, failed: Int, declined: Int, stopped: Int): Int = when (status) {
    "completed" -> completed
    "failed" -> failed
    "declined" -> declined
    "stopped" -> stopped
    else -> running
}

internal fun toolNameId(tool: String): Int? = when (tool) {
    "link_pull_request" -> R.string.core_tool_link_pull_request
    "link_pull_requests" -> R.string.core_tool_link_pull_requests
    "unlink_pull_request" -> R.string.core_tool_unlink_pull_request
    "unlink_pull_requests" -> R.string.core_tool_unlink_pull_requests
    "list_thread_pull_requests" -> R.string.core_tool_list_thread_pull_requests
    "watch_pull_request" -> R.string.core_tool_watch_pull_request
    "unwatch_pull_request" -> R.string.core_tool_unwatch_pull_request
    "write_pull_request_guides" -> R.string.core_tool_write_pull_request_guides
    "read_pull_request_guide" -> R.string.core_tool_read_pull_request_guide
    "pull_request_read" -> R.string.core_tool_pull_request_read
    "pull_request_list" -> R.string.core_tool_pull_request_list
    "pull_request_create" -> R.string.core_tool_pull_request_create
    "pull_request_update" -> R.string.core_tool_pull_request_update
    "pull_request_respond" -> R.string.core_tool_pull_request_respond
    "pull_request_review" -> R.string.core_tool_pull_request_review
    "ci_logs" -> R.string.core_tool_ci_logs
    "ci_rerun" -> R.string.core_tool_ci_rerun
    "pull_request_merge" -> R.string.core_tool_pull_request_merge
    "list_issues" -> R.string.core_tool_list_issues
    "read_issue" -> R.string.core_tool_read_issue
    "create_issue" -> R.string.core_tool_create_issue
    "comment_on_issue" -> R.string.core_tool_comment_on_issue
    "set_issue_state" -> R.string.core_tool_set_issue_state
    "link_issue" -> R.string.core_tool_link_issue
    "unlink_issue" -> R.string.core_tool_unlink_issue
    "list_thread_issues" -> R.string.core_tool_list_thread_issues
    "orchestrator_capabilities" -> R.string.core_tool_orchestrator_capabilities
    "delegate_task" -> R.string.core_tool_delegate_task
    "task_status" -> R.string.core_tool_task_status
    "task_cancel" -> R.string.core_tool_task_cancel
    "schedule_task" -> R.string.core_tool_schedule_task
    "list_scheduled_tasks" -> R.string.core_tool_list_scheduled_tasks
    "update_scheduled_task" -> R.string.core_tool_update_scheduled_task
    "delete_scheduled_task" -> R.string.core_tool_delete_scheduled_task
    "request_secret" -> R.string.core_tool_request_secret
    "create_threads" -> R.string.core_tool_create_threads
    "t3_thread_start" -> R.string.core_tool_t3_thread_start
    "t3_thread_list" -> R.string.core_tool_t3_thread_list
    "t3_thread_read" -> R.string.core_tool_t3_thread_read
    "t3_thread_send" -> R.string.core_tool_t3_thread_send
    "t3_thread_wait" -> R.string.core_tool_t3_thread_wait
    "t3_workflow_stop" -> R.string.core_tool_t3_workflow_stop
    "t3_background_wait" -> R.string.core_tool_t3_background_wait
    "t3_thread_interrupt" -> R.string.core_tool_t3_thread_interrupt
    "t3_thread_force_stop" -> R.string.core_tool_t3_thread_interrupt
    "t3_worktree_handoff" -> R.string.core_tool_t3_worktree_handoff
    "t3_worktree_status" -> R.string.core_tool_t3_worktree_status
    "run_scheduled_task_now" -> R.string.core_tool_run_scheduled_task_now
    "t3_queue" -> R.string.core_tool_t3_queue
    "t3_pending_request" -> R.string.core_tool_t3_pending_request
    "t3_workflow" -> R.string.core_tool_t3_workflow
    "t3_submit_output" -> R.string.core_tool_t3_submit_output
    "t3_queue_list" -> R.string.core_tool_t3_queue_list
    "t3_queue_read" -> R.string.core_tool_t3_queue_read
    "t3_queue_edit" -> R.string.core_tool_t3_queue_edit
    "t3_queue_cancel" -> R.string.core_tool_t3_queue_cancel
    "t3_queue_reorder" -> R.string.core_tool_t3_queue_reorder
    "t3_queue_promote_to_steer" -> R.string.core_tool_t3_queue_promote_to_steer
    "t3_pending_request_list" -> R.string.core_tool_t3_pending_request_list
    "t3_pending_request_read" -> R.string.core_tool_t3_pending_request_read
    "t3_pending_request_respond" -> R.string.core_tool_t3_pending_request_respond
    "t3_thread_configuration" -> R.string.core_tool_t3_thread_configuration
    "t3_thread_configure" -> R.string.core_tool_t3_thread_configure
    "t3_thread_transfer" -> R.string.core_tool_t3_thread_transfer
    "t3_thread_fork" -> R.string.core_tool_t3_thread_fork
    "t3_thread_merge_back" -> R.string.core_tool_t3_thread_merge_back
    "t3_thread_search" -> R.string.core_tool_t3_thread_search
    "t3_thread_transfers" -> R.string.core_tool_t3_thread_transfers
    "t3_thread_organize" -> R.string.core_tool_t3_thread_organize
    "t3_thread_group" -> R.string.core_tool_t3_thread_organize
    "t3_thread_update" -> R.string.core_tool_t3_thread_update
    "t3_worktree_list" -> R.string.core_tool_t3_worktree_list
    "t3_environment_read" -> R.string.core_tool_t3_environment_read
    "t3_thread_handoff" -> R.string.core_tool_t3_thread_handoff
    "t3_environment_links" -> R.string.core_tool_t3_environment_links
    "t3_environment_link" -> R.string.core_tool_t3_environment_link
    "t3_environment_unlink" -> R.string.core_tool_t3_environment_unlink
    "t3_environment_preferences_update" -> R.string.core_tool_t3_environment_preferences_update
    "t3_theme_read" -> R.string.core_tool_t3_theme_read
    "t3_theme_set" -> R.string.core_tool_t3_theme_set
    "t3_widget_set" -> R.string.core_tool_t3_widget_set
    "t3_widget_list" -> R.string.core_tool_t3_widget_list
    "t3_widget_delete" -> R.string.core_tool_t3_widget_delete
    "t3_mcp_servers_read" -> R.string.core_tool_t3_mcp_servers_read
    "t3_mcp_server_update" -> R.string.core_tool_t3_mcp_server_update
    "t3_thread_launch" -> R.string.core_tool_t3_thread_launch
    "t3_thread_import" -> R.string.core_tool_t3_thread_import
    "t3_project_list" -> R.string.core_tool_t3_project_list
    "t3_project_read" -> R.string.core_tool_t3_project_read
    "t3_project_create" -> R.string.core_tool_t3_project_create
    "t3_project_update" -> R.string.core_tool_t3_project_update
    "t3_project_delete" -> R.string.core_tool_t3_project_delete
    "t3_project_clone" -> R.string.core_tool_t3_project_clone
    "t3_attachment_prepare_upload" -> R.string.core_tool_t3_attachment_prepare_upload
    "t3_attachment_discard" -> R.string.core_tool_t3_attachment_discard
    "t3_thread_send_attachments" -> R.string.core_tool_t3_thread_send_attachments
    "html_preview" -> R.string.core_tool_html_preview
    "html_render" -> R.string.core_tool_html_render
    "send_to_user" -> R.string.core_tool_send_to_user
    "t3_feedback" -> R.string.core_tool_t3_feedback
    "tool_search" -> R.string.core_tool_tool_search
    "preview_status" -> R.string.core_tool_preview_status
    "preview_open" -> R.string.core_tool_preview_open
    "preview_navigate" -> R.string.core_tool_preview_navigate
    "preview_dialog" -> R.string.core_tool_preview_dialog
    "preview_snapshot" -> R.string.core_tool_preview_snapshot
    "preview_act" -> R.string.core_tool_preview_act
    "preview_click" -> R.string.core_tool_preview_click
    "preview_press" -> R.string.core_tool_preview_press
    "preview_type" -> R.string.core_tool_preview_type
    "preview_hover" -> R.string.core_tool_preview_hover
    "preview_select" -> R.string.core_tool_preview_select
    "preview_drag" -> R.string.core_tool_preview_drag
    "preview_upload" -> R.string.core_tool_preview_upload
    "preview_scroll" -> R.string.core_tool_preview_scroll
    "preview_resize" -> R.string.core_tool_preview_resize
    "preview_evaluate" -> R.string.core_tool_preview_evaluate
    "preview_wait_for" -> R.string.core_tool_preview_wait_for
    "preview_set_appearance" -> R.string.core_tool_preview_set_appearance
    "preview_recording_start" -> R.string.core_tool_preview_recording_start
    "preview_recording_stop" -> R.string.core_tool_preview_recording_stop
    "t3_preview_list" -> R.string.core_tool_t3_preview_list
    "t3_preview_close" -> R.string.core_tool_t3_preview_close
    "device_list" -> R.string.core_tool_device_list
    "device_open" -> R.string.core_tool_device_open
    "device_screenshot" -> R.string.core_tool_device_screenshot
    "device_close" -> R.string.core_tool_device_close
    "pull_request_search" -> R.string.core_tool_pull_request_search
    "t3_mcp_server_remove" -> R.string.core_tool_t3_mcp_server_remove
    else -> null
}

/** Running, completed, failed, declined and stopped, in this order. */
internal fun toolCallId(tool: String, status: String): Int? = when (tool) {
    "link_pull_request" -> pick(status, R.string.core_tool_link_pull_request_running, R.string.core_tool_link_pull_request_completed, R.string.core_tool_link_pull_request_failed, R.string.core_tool_link_pull_request_declined, R.string.core_tool_link_pull_request_stopped)
    "link_pull_requests" -> pick(status, R.string.core_tool_link_pull_requests_running, R.string.core_tool_link_pull_requests_completed, R.string.core_tool_link_pull_requests_failed, R.string.core_tool_link_pull_requests_declined, R.string.core_tool_link_pull_requests_stopped)
    "unlink_pull_request" -> pick(status, R.string.core_tool_unlink_pull_request_running, R.string.core_tool_unlink_pull_request_completed, R.string.core_tool_unlink_pull_request_failed, R.string.core_tool_unlink_pull_request_declined, R.string.core_tool_unlink_pull_request_stopped)
    "unlink_pull_requests" -> pick(status, R.string.core_tool_unlink_pull_requests_running, R.string.core_tool_unlink_pull_requests_completed, R.string.core_tool_unlink_pull_requests_failed, R.string.core_tool_unlink_pull_requests_declined, R.string.core_tool_unlink_pull_requests_stopped)
    "list_thread_pull_requests" -> pick(status, R.string.core_tool_list_thread_pull_requests_running, R.string.core_tool_list_thread_pull_requests_completed, R.string.core_tool_list_thread_pull_requests_failed, R.string.core_tool_list_thread_pull_requests_declined, R.string.core_tool_list_thread_pull_requests_stopped)
    "watch_pull_request" -> pick(status, R.string.core_tool_watch_pull_request_running, R.string.core_tool_watch_pull_request_running, R.string.core_tool_watch_pull_request_failed, R.string.core_tool_watch_pull_request_declined, R.string.core_tool_watch_pull_request_stopped)
    "unwatch_pull_request" -> pick(status, R.string.core_tool_unwatch_pull_request_running, R.string.core_tool_unwatch_pull_request_completed, R.string.core_tool_unwatch_pull_request_failed, R.string.core_tool_unwatch_pull_request_declined, R.string.core_tool_unwatch_pull_request_stopped)
    "write_pull_request_guides" -> pick(status, R.string.core_tool_write_pull_request_guides_running, R.string.core_tool_write_pull_request_guides_completed, R.string.core_tool_write_pull_request_guides_failed, R.string.core_tool_write_pull_request_guides_declined, R.string.core_tool_write_pull_request_guides_stopped)
    "read_pull_request_guide" -> pick(status, R.string.core_tool_read_pull_request_guide_running, R.string.core_tool_read_pull_request_guide_completed, R.string.core_tool_read_pull_request_guide_failed, R.string.core_tool_read_pull_request_guide_declined, R.string.core_tool_read_pull_request_guide_stopped)
    "pull_request_read" -> pick(status, R.string.core_tool_pull_request_read_running, R.string.core_tool_pull_request_read_completed, R.string.core_tool_pull_request_read_failed, R.string.core_tool_pull_request_read_declined, R.string.core_tool_pull_request_read_stopped)
    "pull_request_list" -> pick(status, R.string.core_tool_pull_request_list_running, R.string.core_tool_pull_request_list_completed, R.string.core_tool_pull_request_list_failed, R.string.core_tool_pull_request_list_declined, R.string.core_tool_pull_request_list_stopped)
    "pull_request_create" -> pick(status, R.string.core_tool_pull_request_create_running, R.string.core_tool_pull_request_create_completed, R.string.core_tool_pull_request_create_failed, R.string.core_tool_pull_request_create_declined, R.string.core_tool_pull_request_create_stopped)
    "pull_request_update" -> pick(status, R.string.core_tool_pull_request_update_running, R.string.core_tool_pull_request_update_completed, R.string.core_tool_pull_request_update_failed, R.string.core_tool_pull_request_update_declined, R.string.core_tool_pull_request_update_stopped)
    "pull_request_respond" -> pick(status, R.string.core_tool_pull_request_respond_running, R.string.core_tool_pull_request_respond_completed, R.string.core_tool_pull_request_respond_failed, R.string.core_tool_pull_request_respond_declined, R.string.core_tool_pull_request_respond_stopped)
    "pull_request_review" -> pick(status, R.string.core_tool_pull_request_review_running, R.string.core_tool_pull_request_review_completed, R.string.core_tool_pull_request_review_failed, R.string.core_tool_pull_request_review_declined, R.string.core_tool_pull_request_review_stopped)
    "ci_logs" -> pick(status, R.string.core_tool_ci_logs_running, R.string.core_tool_ci_logs_completed, R.string.core_tool_ci_logs_failed, R.string.core_tool_ci_logs_declined, R.string.core_tool_ci_logs_stopped)
    "ci_rerun" -> pick(status, R.string.core_tool_ci_rerun_running, R.string.core_tool_ci_rerun_completed, R.string.core_tool_ci_rerun_failed, R.string.core_tool_ci_rerun_declined, R.string.core_tool_ci_rerun_stopped)
    "pull_request_merge" -> pick(status, R.string.core_tool_pull_request_merge_running, R.string.core_tool_pull_request_merge_completed, R.string.core_tool_pull_request_merge_failed, R.string.core_tool_pull_request_merge_declined, R.string.core_tool_pull_request_merge_stopped)
    "list_issues" -> pick(status, R.string.core_tool_list_issues_running, R.string.core_tool_list_issues_completed, R.string.core_tool_list_issues_failed, R.string.core_tool_list_issues_declined, R.string.core_tool_list_issues_stopped)
    "read_issue" -> pick(status, R.string.core_tool_read_issue_running, R.string.core_tool_read_issue_completed, R.string.core_tool_read_issue_failed, R.string.core_tool_read_issue_declined, R.string.core_tool_read_issue_stopped)
    "create_issue" -> pick(status, R.string.core_tool_create_issue_running, R.string.core_tool_create_issue_completed, R.string.core_tool_create_issue_failed, R.string.core_tool_create_issue_declined, R.string.core_tool_create_issue_stopped)
    "comment_on_issue" -> pick(status, R.string.core_tool_comment_on_issue_running, R.string.core_tool_comment_on_issue_completed, R.string.core_tool_comment_on_issue_failed, R.string.core_tool_comment_on_issue_declined, R.string.core_tool_comment_on_issue_stopped)
    "set_issue_state" -> pick(status, R.string.core_tool_set_issue_state_running, R.string.core_tool_set_issue_state_completed, R.string.core_tool_set_issue_state_failed, R.string.core_tool_set_issue_state_declined, R.string.core_tool_set_issue_state_stopped)
    "link_issue" -> pick(status, R.string.core_tool_link_issue_running, R.string.core_tool_link_issue_completed, R.string.core_tool_link_issue_failed, R.string.core_tool_link_issue_declined, R.string.core_tool_link_issue_stopped)
    "unlink_issue" -> pick(status, R.string.core_tool_unlink_issue_running, R.string.core_tool_unlink_issue_completed, R.string.core_tool_unlink_issue_failed, R.string.core_tool_unlink_issue_declined, R.string.core_tool_unlink_issue_stopped)
    "list_thread_issues" -> pick(status, R.string.core_tool_list_thread_issues_running, R.string.core_tool_list_thread_issues_completed, R.string.core_tool_list_thread_issues_failed, R.string.core_tool_list_thread_issues_declined, R.string.core_tool_list_thread_issues_stopped)
    "orchestrator_capabilities" -> pick(status, R.string.core_tool_orchestrator_capabilities_running, R.string.core_tool_orchestrator_capabilities_completed, R.string.core_tool_orchestrator_capabilities_failed, R.string.core_tool_orchestrator_capabilities_declined, R.string.core_tool_orchestrator_capabilities_stopped)
    "delegate_task" -> pick(status, R.string.core_tool_delegate_task_running, R.string.core_tool_delegate_task_completed, R.string.core_tool_delegate_task_failed, R.string.core_tool_delegate_task_declined, R.string.core_tool_delegate_task_stopped)
    "task_status" -> pick(status, R.string.core_tool_task_status_running, R.string.core_tool_task_status_completed, R.string.core_tool_task_status_failed, R.string.core_tool_task_status_declined, R.string.core_tool_task_status_stopped)
    "task_cancel" -> pick(status, R.string.core_tool_task_cancel_running, R.string.core_tool_task_cancel_completed, R.string.core_tool_task_cancel_failed, R.string.core_tool_task_cancel_declined, R.string.core_tool_task_cancel_stopped)
    "schedule_task" -> pick(status, R.string.core_tool_schedule_task_running, R.string.core_tool_schedule_task_completed, R.string.core_tool_schedule_task_failed, R.string.core_tool_schedule_task_declined, R.string.core_tool_schedule_task_stopped)
    "list_scheduled_tasks" -> pick(status, R.string.core_tool_list_scheduled_tasks_running, R.string.core_tool_list_scheduled_tasks_completed, R.string.core_tool_list_scheduled_tasks_failed, R.string.core_tool_list_scheduled_tasks_declined, R.string.core_tool_list_scheduled_tasks_stopped)
    "update_scheduled_task" -> pick(status, R.string.core_tool_update_scheduled_task_running, R.string.core_tool_update_scheduled_task_completed, R.string.core_tool_update_scheduled_task_failed, R.string.core_tool_update_scheduled_task_declined, R.string.core_tool_update_scheduled_task_stopped)
    "delete_scheduled_task" -> pick(status, R.string.core_tool_delete_scheduled_task_running, R.string.core_tool_delete_scheduled_task_completed, R.string.core_tool_delete_scheduled_task_failed, R.string.core_tool_delete_scheduled_task_declined, R.string.core_tool_delete_scheduled_task_stopped)
    "request_secret" -> pick(status, R.string.core_tool_request_secret_running, R.string.core_tool_request_secret_completed, R.string.core_tool_request_secret_failed, R.string.core_tool_request_secret_declined, R.string.core_tool_request_secret_stopped)
    "create_threads" -> pick(status, R.string.core_tool_create_threads_running, R.string.core_tool_create_threads_completed, R.string.core_tool_create_threads_failed, R.string.core_tool_create_threads_declined, R.string.core_tool_create_threads_stopped)
    "t3_thread_start" -> pick(status, R.string.core_tool_t3_thread_start_running, R.string.core_tool_t3_thread_start_completed, R.string.core_tool_t3_thread_start_failed, R.string.core_tool_t3_thread_start_declined, R.string.core_tool_t3_thread_start_stopped)
    "t3_thread_list" -> pick(status, R.string.core_tool_t3_thread_list_running, R.string.core_tool_t3_thread_list_completed, R.string.core_tool_t3_thread_list_failed, R.string.core_tool_t3_thread_list_declined, R.string.core_tool_t3_thread_list_stopped)
    "t3_thread_read" -> pick(status, R.string.core_tool_t3_thread_read_running, R.string.core_tool_t3_thread_read_completed, R.string.core_tool_t3_thread_read_failed, R.string.core_tool_t3_thread_read_declined, R.string.core_tool_t3_thread_read_stopped)
    "t3_thread_send" -> pick(status, R.string.core_tool_t3_thread_send_running, R.string.core_tool_t3_thread_send_completed, R.string.core_tool_t3_thread_send_failed, R.string.core_tool_t3_thread_send_declined, R.string.core_tool_t3_thread_send_stopped)
    "t3_thread_wait" -> pick(status, R.string.core_tool_t3_thread_wait_running, R.string.core_tool_t3_thread_wait_completed, R.string.core_tool_t3_thread_wait_failed, R.string.core_tool_t3_thread_wait_declined, R.string.core_tool_t3_thread_wait_stopped)
    "t3_workflow_stop" -> pick(status, R.string.core_tool_t3_workflow_stop_running, R.string.core_tool_t3_workflow_stop_completed, R.string.core_tool_t3_workflow_stop_failed, R.string.core_tool_t3_workflow_stop_declined, R.string.core_tool_t3_workflow_stop_stopped)
    "t3_background_wait" -> pick(status, R.string.core_tool_t3_background_wait_running, R.string.core_tool_t3_background_wait_completed, R.string.core_tool_t3_background_wait_failed, R.string.core_tool_t3_background_wait_declined, R.string.core_tool_t3_background_wait_stopped)
    "t3_thread_interrupt" -> pick(status, R.string.core_tool_t3_thread_interrupt_running, R.string.core_tool_t3_thread_interrupt_completed, R.string.core_tool_t3_thread_interrupt_failed, R.string.core_tool_t3_thread_interrupt_declined, R.string.core_tool_t3_thread_interrupt_stopped)
    "t3_thread_force_stop" -> pick(status, R.string.core_tool_t3_thread_interrupt_running, R.string.core_tool_t3_thread_interrupt_completed, R.string.core_tool_t3_thread_interrupt_failed, R.string.core_tool_t3_thread_interrupt_declined, R.string.core_tool_t3_thread_interrupt_stopped)
    "t3_worktree_handoff" -> pick(status, R.string.core_tool_t3_worktree_handoff_running, R.string.core_tool_t3_worktree_handoff_completed, R.string.core_tool_t3_worktree_handoff_failed, R.string.core_tool_t3_worktree_handoff_declined, R.string.core_tool_t3_worktree_handoff_stopped)
    "t3_worktree_status" -> pick(status, R.string.core_tool_t3_worktree_status_running, R.string.core_tool_t3_worktree_status_completed, R.string.core_tool_t3_worktree_status_failed, R.string.core_tool_t3_worktree_status_declined, R.string.core_tool_t3_worktree_status_stopped)
    "run_scheduled_task_now" -> pick(status, R.string.core_tool_run_scheduled_task_now_running, R.string.core_tool_run_scheduled_task_now_completed, R.string.core_tool_run_scheduled_task_now_failed, R.string.core_tool_run_scheduled_task_now_declined, R.string.core_tool_run_scheduled_task_now_stopped)
    "t3_queue" -> pick(status, R.string.core_tool_t3_queue_running, R.string.core_tool_t3_queue_completed, R.string.core_tool_t3_queue_failed, R.string.core_tool_t3_queue_declined, R.string.core_tool_t3_queue_stopped)
    "t3_pending_request" -> pick(status, R.string.core_tool_t3_pending_request_running, R.string.core_tool_t3_pending_request_completed, R.string.core_tool_t3_pending_request_failed, R.string.core_tool_t3_pending_request_declined, R.string.core_tool_t3_pending_request_stopped)
    "t3_workflow" -> pick(status, R.string.core_tool_t3_workflow_running, R.string.core_tool_t3_workflow_completed, R.string.core_tool_t3_workflow_failed, R.string.core_tool_t3_workflow_declined, R.string.core_tool_t3_workflow_stopped)
    "t3_submit_output" -> pick(status, R.string.core_tool_t3_submit_output_running, R.string.core_tool_t3_submit_output_completed, R.string.core_tool_t3_submit_output_failed, R.string.core_tool_t3_submit_output_declined, R.string.core_tool_t3_submit_output_stopped)
    "t3_queue_list" -> pick(status, R.string.core_tool_t3_queue_list_running, R.string.core_tool_t3_queue_list_completed, R.string.core_tool_t3_queue_list_failed, R.string.core_tool_t3_queue_list_declined, R.string.core_tool_t3_queue_list_stopped)
    "t3_queue_read" -> pick(status, R.string.core_tool_t3_queue_read_running, R.string.core_tool_t3_queue_read_completed, R.string.core_tool_t3_queue_read_failed, R.string.core_tool_t3_queue_read_declined, R.string.core_tool_t3_queue_read_stopped)
    "t3_queue_edit" -> pick(status, R.string.core_tool_t3_queue_edit_running, R.string.core_tool_t3_queue_edit_completed, R.string.core_tool_t3_queue_edit_failed, R.string.core_tool_t3_queue_edit_declined, R.string.core_tool_t3_queue_edit_stopped)
    "t3_queue_cancel" -> pick(status, R.string.core_tool_t3_queue_cancel_running, R.string.core_tool_t3_queue_cancel_completed, R.string.core_tool_t3_queue_cancel_failed, R.string.core_tool_t3_queue_cancel_declined, R.string.core_tool_t3_queue_cancel_stopped)
    "t3_queue_reorder" -> pick(status, R.string.core_tool_t3_queue_reorder_running, R.string.core_tool_t3_queue_reorder_completed, R.string.core_tool_t3_queue_reorder_failed, R.string.core_tool_t3_queue_reorder_declined, R.string.core_tool_t3_queue_reorder_stopped)
    "t3_queue_promote_to_steer" -> pick(status, R.string.core_tool_t3_queue_promote_to_steer_running, R.string.core_tool_t3_queue_promote_to_steer_completed, R.string.core_tool_t3_queue_promote_to_steer_failed, R.string.core_tool_t3_queue_promote_to_steer_declined, R.string.core_tool_t3_queue_promote_to_steer_stopped)
    "t3_pending_request_list" -> pick(status, R.string.core_tool_t3_pending_request_list_running, R.string.core_tool_t3_pending_request_list_completed, R.string.core_tool_t3_pending_request_list_failed, R.string.core_tool_t3_pending_request_list_declined, R.string.core_tool_t3_pending_request_list_stopped)
    "t3_pending_request_read" -> pick(status, R.string.core_tool_t3_pending_request_read_running, R.string.core_tool_t3_pending_request_read_completed, R.string.core_tool_t3_pending_request_read_failed, R.string.core_tool_t3_pending_request_read_declined, R.string.core_tool_t3_pending_request_read_stopped)
    "t3_pending_request_respond" -> pick(status, R.string.core_tool_t3_pending_request_respond_running, R.string.core_tool_t3_pending_request_respond_completed, R.string.core_tool_t3_pending_request_respond_failed, R.string.core_tool_t3_pending_request_respond_declined, R.string.core_tool_t3_pending_request_respond_stopped)
    "t3_thread_configuration" -> pick(status, R.string.core_tool_t3_thread_configuration_running, R.string.core_tool_t3_thread_configuration_completed, R.string.core_tool_t3_thread_configuration_failed, R.string.core_tool_t3_thread_configuration_declined, R.string.core_tool_t3_thread_configuration_stopped)
    "t3_thread_configure" -> pick(status, R.string.core_tool_t3_thread_configure_running, R.string.core_tool_t3_thread_configure_completed, R.string.core_tool_t3_thread_configure_failed, R.string.core_tool_t3_thread_configure_declined, R.string.core_tool_t3_thread_configure_stopped)
    "t3_thread_transfer" -> pick(status, R.string.core_tool_t3_thread_transfer_running, R.string.core_tool_t3_thread_transfer_completed, R.string.core_tool_t3_thread_transfer_failed, R.string.core_tool_t3_thread_transfer_declined, R.string.core_tool_t3_thread_transfer_stopped)
    "t3_thread_fork" -> pick(status, R.string.core_tool_t3_thread_fork_running, R.string.core_tool_t3_thread_fork_completed, R.string.core_tool_t3_thread_fork_failed, R.string.core_tool_t3_thread_fork_declined, R.string.core_tool_t3_thread_fork_stopped)
    "t3_thread_merge_back" -> pick(status, R.string.core_tool_t3_thread_merge_back_running, R.string.core_tool_t3_thread_merge_back_completed, R.string.core_tool_t3_thread_merge_back_failed, R.string.core_tool_t3_thread_merge_back_declined, R.string.core_tool_t3_thread_merge_back_stopped)
    "t3_thread_search" -> pick(status, R.string.core_tool_t3_thread_search_running, R.string.core_tool_t3_thread_search_completed, R.string.core_tool_t3_thread_search_failed, R.string.core_tool_t3_thread_search_declined, R.string.core_tool_t3_thread_search_stopped)
    "t3_thread_transfers" -> pick(status, R.string.core_tool_t3_thread_transfers_running, R.string.core_tool_t3_thread_transfers_completed, R.string.core_tool_t3_thread_transfers_failed, R.string.core_tool_t3_thread_transfers_declined, R.string.core_tool_t3_thread_transfers_stopped)
    "t3_thread_organize" -> pick(status, R.string.core_tool_t3_thread_organize_running, R.string.core_tool_t3_thread_organize_completed, R.string.core_tool_t3_thread_organize_failed, R.string.core_tool_t3_thread_organize_declined, R.string.core_tool_t3_thread_organize_stopped)
    "t3_thread_group" -> pick(status, R.string.core_tool_t3_thread_organize_running, R.string.core_tool_t3_thread_organize_completed, R.string.core_tool_t3_thread_organize_failed, R.string.core_tool_t3_thread_organize_declined, R.string.core_tool_t3_thread_organize_stopped)
    "t3_thread_update" -> pick(status, R.string.core_tool_t3_thread_update_running, R.string.core_tool_t3_thread_update_completed, R.string.core_tool_t3_thread_update_failed, R.string.core_tool_t3_thread_update_declined, R.string.core_tool_t3_thread_update_stopped)
    "t3_worktree_list" -> pick(status, R.string.core_tool_t3_worktree_list_running, R.string.core_tool_t3_worktree_list_completed, R.string.core_tool_t3_worktree_list_failed, R.string.core_tool_t3_worktree_list_declined, R.string.core_tool_t3_worktree_list_stopped)
    "t3_environment_read" -> pick(status, R.string.core_tool_t3_environment_read_running, R.string.core_tool_t3_environment_read_completed, R.string.core_tool_t3_environment_read_failed, R.string.core_tool_t3_environment_read_declined, R.string.core_tool_t3_environment_read_stopped)
    "t3_thread_handoff" -> pick(status, R.string.core_tool_t3_thread_handoff_running, R.string.core_tool_t3_thread_handoff_completed, R.string.core_tool_t3_thread_handoff_failed, R.string.core_tool_t3_thread_handoff_declined, R.string.core_tool_t3_thread_handoff_stopped)
    "t3_environment_links" -> pick(status, R.string.core_tool_t3_environment_links_running, R.string.core_tool_t3_environment_links_completed, R.string.core_tool_t3_environment_links_failed, R.string.core_tool_t3_environment_links_declined, R.string.core_tool_t3_environment_links_stopped)
    "t3_environment_link" -> pick(status, R.string.core_tool_t3_environment_link_running, R.string.core_tool_t3_environment_link_completed, R.string.core_tool_t3_environment_link_failed, R.string.core_tool_t3_environment_link_declined, R.string.core_tool_t3_environment_link_stopped)
    "t3_environment_unlink" -> pick(status, R.string.core_tool_t3_environment_unlink_running, R.string.core_tool_t3_environment_unlink_completed, R.string.core_tool_t3_environment_unlink_failed, R.string.core_tool_t3_environment_unlink_declined, R.string.core_tool_t3_environment_unlink_stopped)
    "t3_environment_preferences_update" -> pick(status, R.string.core_tool_t3_environment_preferences_update_running, R.string.core_tool_t3_environment_preferences_update_completed, R.string.core_tool_t3_environment_preferences_update_failed, R.string.core_tool_t3_environment_preferences_update_declined, R.string.core_tool_t3_environment_preferences_update_stopped)
    "t3_theme_read" -> pick(status, R.string.core_tool_t3_theme_read_running, R.string.core_tool_t3_theme_read_completed, R.string.core_tool_t3_theme_read_failed, R.string.core_tool_t3_theme_read_declined, R.string.core_tool_t3_theme_read_stopped)
    "t3_theme_set" -> pick(status, R.string.core_tool_t3_theme_set_running, R.string.core_tool_t3_theme_set_completed, R.string.core_tool_t3_theme_set_failed, R.string.core_tool_t3_theme_set_declined, R.string.core_tool_t3_theme_set_stopped)
    "t3_widget_set" -> pick(status, R.string.core_tool_t3_widget_set_running, R.string.core_tool_t3_widget_set_completed, R.string.core_tool_t3_widget_set_failed, R.string.core_tool_t3_widget_set_declined, R.string.core_tool_t3_widget_set_stopped)
    "t3_widget_list" -> pick(status, R.string.core_tool_t3_widget_list_running, R.string.core_tool_t3_widget_list_completed, R.string.core_tool_t3_widget_list_failed, R.string.core_tool_t3_widget_list_declined, R.string.core_tool_t3_widget_list_stopped)
    "t3_widget_delete" -> pick(status, R.string.core_tool_t3_widget_delete_running, R.string.core_tool_t3_widget_delete_completed, R.string.core_tool_t3_widget_delete_failed, R.string.core_tool_t3_widget_delete_declined, R.string.core_tool_t3_widget_delete_stopped)
    "t3_mcp_servers_read" -> pick(status, R.string.core_tool_t3_mcp_servers_read_running, R.string.core_tool_t3_mcp_servers_read_completed, R.string.core_tool_t3_mcp_servers_read_failed, R.string.core_tool_t3_mcp_servers_read_declined, R.string.core_tool_t3_mcp_servers_read_stopped)
    "t3_mcp_server_update" -> pick(status, R.string.core_tool_t3_mcp_server_update_running, R.string.core_tool_t3_mcp_server_update_completed, R.string.core_tool_t3_mcp_server_update_failed, R.string.core_tool_t3_mcp_server_update_declined, R.string.core_tool_t3_mcp_server_update_stopped)
    "t3_thread_launch" -> pick(status, R.string.core_tool_t3_thread_launch_running, R.string.core_tool_t3_thread_launch_completed, R.string.core_tool_t3_thread_launch_failed, R.string.core_tool_t3_thread_launch_declined, R.string.core_tool_t3_thread_launch_stopped)
    "t3_thread_import" -> pick(status, R.string.core_tool_t3_thread_import_running, R.string.core_tool_t3_thread_import_completed, R.string.core_tool_t3_thread_import_failed, R.string.core_tool_t3_thread_import_declined, R.string.core_tool_t3_thread_import_stopped)
    "t3_project_list" -> pick(status, R.string.core_tool_t3_project_list_running, R.string.core_tool_t3_project_list_completed, R.string.core_tool_t3_project_list_failed, R.string.core_tool_t3_project_list_declined, R.string.core_tool_t3_project_list_stopped)
    "t3_project_read" -> pick(status, R.string.core_tool_t3_project_read_running, R.string.core_tool_t3_project_read_completed, R.string.core_tool_t3_project_read_failed, R.string.core_tool_t3_project_read_declined, R.string.core_tool_t3_project_read_stopped)
    "t3_project_create" -> pick(status, R.string.core_tool_t3_project_create_running, R.string.core_tool_t3_project_create_completed, R.string.core_tool_t3_project_create_failed, R.string.core_tool_t3_project_create_declined, R.string.core_tool_t3_project_create_stopped)
    "t3_project_update" -> pick(status, R.string.core_tool_t3_project_update_running, R.string.core_tool_t3_project_update_completed, R.string.core_tool_t3_project_update_failed, R.string.core_tool_t3_project_update_declined, R.string.core_tool_t3_project_update_stopped)
    "t3_project_delete" -> pick(status, R.string.core_tool_t3_project_delete_running, R.string.core_tool_t3_project_delete_completed, R.string.core_tool_t3_project_delete_failed, R.string.core_tool_t3_project_delete_declined, R.string.core_tool_t3_project_delete_stopped)
    "t3_project_clone" -> pick(status, R.string.core_tool_t3_project_clone_running, R.string.core_tool_t3_project_clone_completed, R.string.core_tool_t3_project_clone_failed, R.string.core_tool_t3_project_clone_declined, R.string.core_tool_t3_project_clone_stopped)
    "t3_attachment_prepare_upload" -> pick(status, R.string.core_tool_t3_attachment_prepare_upload_running, R.string.core_tool_t3_attachment_prepare_upload_completed, R.string.core_tool_t3_attachment_prepare_upload_failed, R.string.core_tool_t3_attachment_prepare_upload_declined, R.string.core_tool_t3_attachment_prepare_upload_stopped)
    "t3_attachment_discard" -> pick(status, R.string.core_tool_t3_attachment_discard_running, R.string.core_tool_t3_attachment_discard_completed, R.string.core_tool_t3_attachment_discard_failed, R.string.core_tool_t3_attachment_discard_declined, R.string.core_tool_t3_attachment_discard_stopped)
    "t3_thread_send_attachments" -> pick(status, R.string.core_tool_t3_thread_send_attachments_running, R.string.core_tool_t3_thread_send_attachments_completed, R.string.core_tool_t3_thread_send_attachments_failed, R.string.core_tool_t3_thread_send_attachments_declined, R.string.core_tool_t3_thread_send_attachments_stopped)
    "html_preview" -> pick(status, R.string.core_tool_html_preview_running, R.string.core_tool_html_preview_completed, R.string.core_tool_html_preview_failed, R.string.core_tool_html_preview_declined, R.string.core_tool_html_preview_stopped)
    "html_render" -> pick(status, R.string.core_tool_html_render_running, R.string.core_tool_html_render_completed, R.string.core_tool_html_render_failed, R.string.core_tool_html_render_declined, R.string.core_tool_html_render_stopped)
    "send_to_user" -> pick(status, R.string.core_tool_send_to_user_running, R.string.core_tool_send_to_user_completed, R.string.core_tool_send_to_user_failed, R.string.core_tool_send_to_user_declined, R.string.core_tool_send_to_user_stopped)
    "t3_feedback" -> pick(status, R.string.core_tool_t3_feedback_running, R.string.core_tool_t3_feedback_completed, R.string.core_tool_t3_feedback_failed, R.string.core_tool_t3_feedback_declined, R.string.core_tool_t3_feedback_stopped)
    "tool_search" -> pick(status, R.string.core_tool_tool_search_running, R.string.core_tool_tool_search_completed, R.string.core_tool_tool_search_failed, R.string.core_tool_tool_search_declined, R.string.core_tool_tool_search_stopped)
    "preview_status" -> pick(status, R.string.core_tool_preview_status_running, R.string.core_tool_preview_status_completed, R.string.core_tool_preview_status_failed, R.string.core_tool_preview_status_declined, R.string.core_tool_preview_status_stopped)
    "preview_open" -> pick(status, R.string.core_tool_preview_open_running, R.string.core_tool_preview_open_completed, R.string.core_tool_preview_open_failed, R.string.core_tool_preview_open_declined, R.string.core_tool_preview_open_stopped)
    "preview_navigate" -> pick(status, R.string.core_tool_preview_navigate_running, R.string.core_tool_preview_navigate_completed, R.string.core_tool_preview_navigate_failed, R.string.core_tool_preview_navigate_declined, R.string.core_tool_preview_navigate_stopped)
    "preview_dialog" -> pick(status, R.string.core_tool_preview_dialog_running, R.string.core_tool_preview_dialog_completed, R.string.core_tool_preview_dialog_failed, R.string.core_tool_preview_dialog_declined, R.string.core_tool_preview_dialog_stopped)
    "preview_snapshot" -> pick(status, R.string.core_tool_preview_snapshot_running, R.string.core_tool_preview_snapshot_completed, R.string.core_tool_preview_snapshot_failed, R.string.core_tool_preview_snapshot_declined, R.string.core_tool_preview_snapshot_stopped)
    "preview_act" -> pick(status, R.string.core_tool_preview_act_running, R.string.core_tool_preview_act_completed, R.string.core_tool_preview_act_failed, R.string.core_tool_preview_act_declined, R.string.core_tool_preview_act_stopped)
    "preview_click" -> pick(status, R.string.core_tool_preview_click_running, R.string.core_tool_preview_click_completed, R.string.core_tool_preview_click_failed, R.string.core_tool_preview_click_declined, R.string.core_tool_preview_click_stopped)
    "preview_press" -> pick(status, R.string.core_tool_preview_press_running, R.string.core_tool_preview_press_completed, R.string.core_tool_preview_press_failed, R.string.core_tool_preview_press_declined, R.string.core_tool_preview_press_stopped)
    "preview_type" -> pick(status, R.string.core_tool_preview_type_running, R.string.core_tool_preview_type_completed, R.string.core_tool_preview_type_failed, R.string.core_tool_preview_type_declined, R.string.core_tool_preview_type_stopped)
    "preview_hover" -> pick(status, R.string.core_tool_preview_hover_running, R.string.core_tool_preview_hover_completed, R.string.core_tool_preview_hover_failed, R.string.core_tool_preview_hover_declined, R.string.core_tool_preview_hover_stopped)
    "preview_select" -> pick(status, R.string.core_tool_preview_select_running, R.string.core_tool_preview_select_completed, R.string.core_tool_preview_select_failed, R.string.core_tool_preview_select_declined, R.string.core_tool_preview_select_stopped)
    "preview_drag" -> pick(status, R.string.core_tool_preview_drag_running, R.string.core_tool_preview_drag_completed, R.string.core_tool_preview_drag_failed, R.string.core_tool_preview_drag_declined, R.string.core_tool_preview_drag_stopped)
    "preview_upload" -> pick(status, R.string.core_tool_preview_upload_running, R.string.core_tool_preview_upload_completed, R.string.core_tool_preview_upload_failed, R.string.core_tool_preview_upload_declined, R.string.core_tool_preview_upload_stopped)
    "preview_scroll" -> pick(status, R.string.core_tool_preview_scroll_running, R.string.core_tool_preview_scroll_completed, R.string.core_tool_preview_scroll_failed, R.string.core_tool_preview_scroll_declined, R.string.core_tool_preview_scroll_stopped)
    "preview_resize" -> pick(status, R.string.core_tool_preview_resize_running, R.string.core_tool_preview_resize_completed, R.string.core_tool_preview_resize_failed, R.string.core_tool_preview_resize_declined, R.string.core_tool_preview_resize_stopped)
    "preview_evaluate" -> pick(status, R.string.core_tool_preview_evaluate_running, R.string.core_tool_preview_evaluate_completed, R.string.core_tool_preview_evaluate_failed, R.string.core_tool_preview_evaluate_declined, R.string.core_tool_preview_evaluate_stopped)
    "preview_wait_for" -> pick(status, R.string.core_tool_preview_wait_for_running, R.string.core_tool_preview_wait_for_completed, R.string.core_tool_preview_wait_for_failed, R.string.core_tool_preview_wait_for_declined, R.string.core_tool_preview_wait_for_stopped)
    "preview_set_appearance" -> pick(status, R.string.core_tool_preview_set_appearance_running, R.string.core_tool_preview_set_appearance, R.string.core_tool_preview_set_appearance_failed, R.string.core_tool_preview_set_appearance_declined, R.string.core_tool_preview_set_appearance_stopped)
    "preview_recording_start" -> pick(status, R.string.core_tool_preview_recording_start_running, R.string.core_tool_preview_recording_start_completed, R.string.core_tool_preview_recording_start_failed, R.string.core_tool_preview_recording_start_declined, R.string.core_tool_preview_recording_start_stopped)
    "preview_recording_stop" -> pick(status, R.string.core_tool_preview_recording_stop_running, R.string.core_tool_preview_recording_stop_completed, R.string.core_tool_preview_recording_stop_failed, R.string.core_tool_preview_recording_stop_declined, R.string.core_tool_preview_recording_stop_stopped)
    "t3_preview_list" -> pick(status, R.string.core_tool_t3_preview_list_running, R.string.core_tool_t3_preview_list_completed, R.string.core_tool_t3_preview_list_failed, R.string.core_tool_t3_preview_list_declined, R.string.core_tool_t3_preview_list_stopped)
    "t3_preview_close" -> pick(status, R.string.core_tool_t3_preview_close_running, R.string.core_tool_t3_preview_close_completed, R.string.core_tool_t3_preview_close_failed, R.string.core_tool_t3_preview_close_declined, R.string.core_tool_t3_preview_close_stopped)
    "device_list" -> pick(status, R.string.core_tool_device_list_running, R.string.core_tool_device_list_completed, R.string.core_tool_device_list_failed, R.string.core_tool_device_list_declined, R.string.core_tool_device_list_stopped)
    "device_open" -> pick(status, R.string.core_tool_device_open_running, R.string.core_tool_device_open_completed, R.string.core_tool_device_open_failed, R.string.core_tool_device_open_declined, R.string.core_tool_device_open_stopped)
    "device_screenshot" -> pick(status, R.string.core_tool_device_screenshot_running, R.string.core_tool_device_screenshot_completed, R.string.core_tool_device_screenshot_failed, R.string.core_tool_device_screenshot_declined, R.string.core_tool_device_screenshot_stopped)
    "device_close" -> pick(status, R.string.core_tool_device_close_running, R.string.core_tool_device_close_completed, R.string.core_tool_device_close_failed, R.string.core_tool_device_close_declined, R.string.core_tool_device_close_stopped)
    "pull_request_search" -> pick(status, R.string.core_tool_pull_request_search_running, R.string.core_tool_pull_request_search_completed, R.string.core_tool_pull_request_search_failed, R.string.core_tool_pull_request_search_declined, R.string.core_tool_pull_request_search_stopped)
    "t3_mcp_server_remove" -> pick(status, R.string.core_tool_t3_mcp_server_remove_running, R.string.core_tool_t3_mcp_server_remove_completed, R.string.core_tool_t3_mcp_server_remove_failed, R.string.core_tool_t3_mcp_server_remove_declined, R.string.core_tool_t3_mcp_server_remove_stopped)
    else -> null
}

internal fun toolCallOnId(tool: String, status: String): Int? = when (tool) {
    "link_pull_request" -> pick(status, R.string.core_tool_link_pull_request_running_number, R.string.core_tool_link_pull_request_completed_number, R.string.core_tool_link_pull_request_failed_number, R.string.core_tool_link_pull_request_declined_number, R.string.core_tool_link_pull_request_stopped_number)
    "link_pull_requests" -> pick(status, R.string.core_tool_link_pull_request_running_number, R.string.core_tool_link_pull_request_completed_number, R.string.core_tool_link_pull_request_failed_number, R.string.core_tool_link_pull_request_declined_number, R.string.core_tool_link_pull_request_stopped_number)
    "unlink_pull_request" -> pick(status, R.string.core_tool_unlink_pull_request_running_number, R.string.core_tool_unlink_pull_request_completed_number, R.string.core_tool_unlink_pull_request_failed_number, R.string.core_tool_unlink_pull_request_declined_number, R.string.core_tool_unlink_pull_request_stopped_number)
    "unlink_pull_requests" -> pick(status, R.string.core_tool_unlink_pull_request_running_number, R.string.core_tool_unlink_pull_request_completed_number, R.string.core_tool_unlink_pull_request_failed_number, R.string.core_tool_unlink_pull_request_declined_number, R.string.core_tool_unlink_pull_request_stopped_number)
    "watch_pull_request" -> pick(status, R.string.core_tool_watch_pull_request_running_number, R.string.core_tool_watch_pull_request_running_number, R.string.core_tool_watch_pull_request_failed_number, R.string.core_tool_watch_pull_request_declined_number, R.string.core_tool_watch_pull_request_stopped_number)
    "unwatch_pull_request" -> pick(status, R.string.core_tool_unwatch_pull_request_running_number, R.string.core_tool_watch_pull_request_stopped_number, R.string.core_tool_unwatch_pull_request_failed_number, R.string.core_tool_unwatch_pull_request_declined_number, R.string.core_tool_unwatch_pull_request_stopped_number)
    else -> null
}

internal fun toolCallsIds(action: String, completed: Boolean): CountedCalls = when (action) {
    "delegate" -> if (completed) CountedCalls(R.plurals.core_tool_calls_delegate) else CountedCalls(R.plurals.core_tool_calls_delegate_tried)
    "thread-interrupt" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_interrupt) else CountedCalls(R.plurals.core_tool_calls_thread_interrupt_tried)
    "workflow-stop" -> if (completed) CountedCalls(R.plurals.core_tool_calls_workflow_stop) else CountedCalls(R.plurals.core_tool_calls_workflow_stop_tried)
    "task-cancel" -> if (completed) CountedCalls(R.plurals.core_tool_calls_task_cancel) else CountedCalls(R.plurals.core_tool_calls_task_cancel_tried)
    "schedule-create" -> if (completed) CountedCalls(R.plurals.core_tool_calls_schedule_create) else CountedCalls(R.plurals.core_tool_calls_schedule_create_tried)
    "schedule-update" -> if (completed) CountedCalls(R.plurals.core_tool_calls_schedule_update) else CountedCalls(R.plurals.core_tool_calls_schedule_update_tried)
    "schedule-delete" -> if (completed) CountedCalls(R.plurals.core_tool_calls_schedule_delete) else CountedCalls(R.plurals.core_tool_calls_schedule_delete_tried)
    "schedule-run" -> if (completed) CountedCalls(R.plurals.core_tool_calls_schedule_run) else CountedCalls(R.plurals.core_tool_calls_schedule_run_tried)
    "thread-fork" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_fork) else CountedCalls(R.plurals.core_tool_calls_thread_fork_tried)
    "thread-merge" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_merge) else CountedCalls(R.plurals.core_tool_calls_thread_merge_tried)
    "thread-update" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_update) else CountedCalls(R.plurals.core_tool_calls_thread_update_tried)
    "queue-read" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_read) else CountedCalls(R.plurals.core_tool_calls_queue_read_tried)
    "queue-edit" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_edit) else CountedCalls(R.plurals.core_tool_calls_queue_edit_tried)
    "queue-cancel" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_cancel) else CountedCalls(R.plurals.core_tool_calls_queue_cancel_tried)
    "queue-reorder" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_reorder) else CountedCalls(R.plurals.core_tool_calls_queue_reorder_tried)
    "queue-steer" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_steer) else CountedCalls(R.plurals.core_tool_calls_queue_steer_tried)
    "question-read" -> if (completed) CountedCalls(R.plurals.core_tool_calls_question_read) else CountedCalls(R.plurals.core_tool_calls_question_read_tried)
    "question-respond" -> if (completed) CountedCalls(R.plurals.core_tool_calls_question_respond) else CountedCalls(R.plurals.core_tool_calls_question_respond_tried)
    "secret-request" -> if (completed) CountedCalls(R.plurals.core_tool_calls_secret_request) else CountedCalls(R.plurals.core_tool_calls_secret_request_tried)
    "worktree-handoff" -> if (completed) CountedCalls(R.plurals.core_tool_calls_worktree_handoff) else CountedCalls(R.plurals.core_tool_calls_worktree_handoff_tried)
    "project-read" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_read) else CountedCalls(R.plurals.core_tool_calls_project_read_tried)
    "project-create" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_create) else CountedCalls(R.plurals.core_tool_calls_project_create_tried)
    "project-update" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_update) else CountedCalls(R.plurals.core_tool_calls_project_update_tried)
    "project-delete" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_delete) else CountedCalls(R.plurals.core_tool_calls_project_delete_tried)
    "project-clone" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_clone) else CountedCalls(R.plurals.core_tool_calls_project_clone_tried)
    "environment-link" -> if (completed) CountedCalls(R.plurals.core_tool_calls_environment_link) else CountedCalls(R.plurals.core_tool_calls_environment_link_tried)
    "environment-unlink" -> if (completed) CountedCalls(R.plurals.core_tool_calls_environment_unlink) else CountedCalls(R.plurals.core_tool_calls_environment_unlink_tried)
    "attachment-prepare" -> if (completed) CountedCalls(R.plurals.core_tool_calls_attachment_prepare) else CountedCalls(R.plurals.core_tool_calls_attachment_prepare_tried)
    "attachment-discard" -> if (completed) CountedCalls(R.plurals.core_tool_calls_attachment_discard) else CountedCalls(R.plurals.core_tool_calls_attachment_discard_tried)
    "watch-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_watch_pr) else CountedCalls(R.plurals.core_tool_calls_watch_pr_tried)
    "unwatch-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_unwatch_pr) else CountedCalls(R.plurals.core_tool_calls_unwatch_pr_tried)
    "read-pr-guide" -> if (completed) CountedCalls(R.plurals.core_tool_calls_read_pr_guide) else CountedCalls(R.plurals.core_tool_calls_read_pr_guide_tried)
    "list-issues" -> if (completed) CountedCalls(R.plurals.core_tool_calls_list_issues) else CountedCalls(R.plurals.core_tool_calls_list_issues_tried)
    "read-issue" -> if (completed) CountedCalls(R.plurals.core_tool_calls_read_issue) else CountedCalls(R.plurals.core_tool_calls_read_issue_tried)
    "create-issue" -> if (completed) CountedCalls(R.plurals.core_tool_calls_create_issue) else CountedCalls(R.plurals.core_tool_calls_create_issue_tried)
    "comment-issue" -> if (completed) CountedCalls(R.plurals.core_tool_calls_comment_issue) else CountedCalls(R.plurals.core_tool_calls_comment_issue_tried)
    "set-issue-state" -> if (completed) CountedCalls(R.plurals.core_tool_calls_set_issue_state) else CountedCalls(R.plurals.core_tool_calls_set_issue_state_tried)
    "link-issue" -> if (completed) CountedCalls(R.plurals.core_tool_calls_link_issue) else CountedCalls(R.plurals.core_tool_calls_link_issue_tried)
    "unlink-issue" -> if (completed) CountedCalls(R.plurals.core_tool_calls_unlink_issue) else CountedCalls(R.plurals.core_tool_calls_unlink_issue_tried)
    "list-thread-issues" -> if (completed) CountedCalls(R.plurals.core_tool_calls_list_thread_issues, R.string.core_tool_calls_list_thread_issues_once) else CountedCalls(R.plurals.core_tool_calls_list_thread_issues_tried, R.string.core_tool_calls_list_thread_issues_tried_once)
    "html-preview" -> if (completed) CountedCalls(R.plurals.core_tool_calls_html_preview) else CountedCalls(R.plurals.core_tool_calls_html_preview_tried)
    "html-render" -> if (completed) CountedCalls(R.plurals.core_tool_calls_html_render) else CountedCalls(R.plurals.core_tool_calls_html_render_tried)
    "send-to-user" -> if (completed) CountedCalls(R.plurals.core_tool_calls_send_to_user) else CountedCalls(R.plurals.core_tool_calls_send_to_user_tried)
    "feedback" -> if (completed) CountedCalls(R.plurals.core_tool_calls_feedback) else CountedCalls(R.plurals.core_tool_calls_feedback_tried)
    "tool-search" -> if (completed) CountedCalls(R.plurals.core_tool_calls_tool_search) else CountedCalls(R.plurals.core_tool_calls_tool_search_tried)
    "thread-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_list) else CountedCalls(R.plurals.core_tool_calls_thread_list_tried)
    "task-status" -> if (completed) CountedCalls(R.plurals.core_tool_calls_task_status) else CountedCalls(R.plurals.core_tool_calls_task_status_tried)
    "background-wait" -> if (completed) CountedCalls(R.plurals.core_tool_calls_background_wait) else CountedCalls(R.plurals.core_tool_calls_background_wait_tried)
    "schedule-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_schedule_list) else CountedCalls(R.plurals.core_tool_calls_schedule_list_tried)
    "thread-configuration" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_configuration) else CountedCalls(R.plurals.core_tool_calls_thread_configuration_tried)
    "thread-configure" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_configure) else CountedCalls(R.plurals.core_tool_calls_thread_configure_tried)
    "thread-search" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_search) else CountedCalls(R.plurals.core_tool_calls_thread_search_tried)
    "thread-transfers" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_transfers) else CountedCalls(R.plurals.core_tool_calls_thread_transfers_tried)
    "thread-organize" -> if (completed) CountedCalls(R.plurals.core_tool_calls_thread_organize) else CountedCalls(R.plurals.core_tool_calls_thread_organize_tried)
    "queue-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_queue_list) else CountedCalls(R.plurals.core_tool_calls_queue_list_tried)
    "question-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_question_list) else CountedCalls(R.plurals.core_tool_calls_question_list_tried)
    "worktree-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_worktree_list) else CountedCalls(R.plurals.core_tool_calls_worktree_list_tried)
    "worktree-status" -> if (completed) CountedCalls(R.plurals.core_tool_calls_worktree_status) else CountedCalls(R.plurals.core_tool_calls_worktree_status_tried)
    "project-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_project_list) else CountedCalls(R.plurals.core_tool_calls_project_list_tried)
    "environment-read" -> if (completed) CountedCalls(R.plurals.core_tool_calls_environment_read) else CountedCalls(R.plurals.core_tool_calls_environment_read_tried)
    "environment-update" -> if (completed) CountedCalls(R.plurals.core_tool_calls_environment_update) else CountedCalls(R.plurals.core_tool_calls_environment_update_tried)
    "theme-read" -> if (completed) CountedCalls(R.plurals.core_tool_calls_theme_read) else CountedCalls(R.plurals.core_tool_calls_theme_read_tried)
    "widget-set" -> if (completed) CountedCalls(R.plurals.core_tool_calls_widget_set) else CountedCalls(R.plurals.core_tool_calls_widget_set_tried)
    "widget-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_widget_list) else CountedCalls(R.plurals.core_tool_calls_widget_list_tried)
    "widget-delete" -> if (completed) CountedCalls(R.plurals.core_tool_calls_widget_delete) else CountedCalls(R.plurals.core_tool_calls_widget_delete_tried)
    "theme-set" -> if (completed) CountedCalls(R.plurals.core_tool_calls_theme_set) else CountedCalls(R.plurals.core_tool_calls_theme_set_tried)
    "mcp-server-list" -> if (completed) CountedCalls(R.plurals.core_tool_calls_mcp_server_list) else CountedCalls(R.plurals.core_tool_calls_mcp_server_list_tried)
    "mcp-server-update" -> if (completed) CountedCalls(R.plurals.core_tool_calls_mcp_server_update) else CountedCalls(R.plurals.core_tool_calls_mcp_server_update_tried)
    "mcp-server-remove" -> if (completed) CountedCalls(R.plurals.core_tool_calls_mcp_server_remove) else CountedCalls(R.plurals.core_tool_calls_mcp_server_remove_tried)
    "environment-links" -> if (completed) CountedCalls(R.plurals.core_tool_calls_environment_links) else CountedCalls(R.plurals.core_tool_calls_environment_links_tried)
    "browser" -> if (completed) CountedCalls(R.plurals.core_tool_calls_browser) else CountedCalls(R.plurals.core_tool_calls_browser_tried)
    "device" -> if (completed) CountedCalls(R.plurals.core_tool_calls_device) else CountedCalls(R.plurals.core_tool_calls_device_tried)
    "capabilities" -> if (completed) CountedCalls(R.plurals.core_tool_calls_capabilities) else CountedCalls(R.plurals.core_tool_calls_capabilities_tried)
    "list-prs" -> if (completed) CountedCalls(R.plurals.core_tool_calls_list_prs, R.string.core_tool_calls_list_prs_once) else CountedCalls(R.plurals.core_tool_calls_list_prs_tried, R.string.core_tool_calls_list_prs_tried_once)
    "read-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_read_pr) else CountedCalls(R.plurals.core_tool_calls_read_pr_tried)
    "list-repo-prs" -> if (completed) CountedCalls(R.plurals.core_tool_calls_list_repo_prs) else CountedCalls(R.plurals.core_tool_calls_list_repo_prs_tried)
    "search-repo-prs" -> if (completed) CountedCalls(R.plurals.core_tool_calls_search_repo_prs, R.string.core_tool_calls_search_repo_prs_once) else CountedCalls(R.plurals.core_tool_calls_search_repo_prs_tried, R.string.core_tool_calls_search_repo_prs_tried_once)
    "update-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_update_pr) else CountedCalls(R.plurals.core_tool_calls_update_pr_tried)
    "respond-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_respond_pr) else CountedCalls(R.plurals.core_tool_calls_respond_pr_tried)
    "ci-logs" -> if (completed) CountedCalls(R.plurals.core_tool_calls_ci_logs) else CountedCalls(R.plurals.core_tool_calls_ci_logs_tried)
    "review-pr" -> if (completed) CountedCalls(R.plurals.core_tool_calls_review_pr) else CountedCalls(R.plurals.core_tool_calls_review_pr_tried)
    else -> if (completed) CountedCalls(R.plurals.core_tool_calls_tool_other) else CountedCalls(R.plurals.core_tool_calls_tool_other_tried)
}
